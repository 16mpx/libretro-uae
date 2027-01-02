// 7Z files for the app's own browser: lists what is inside and unpacks single files.
// The reader is the LZMA SDK that the core uses too. Its SzArEx_Extract puts a whole solid block in memory, which can be
// gigabytes for a big collection, so the usual methods (copy, LZMA, LZMA2) are unpacked as a stream here.
#include <jni.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "7z.h"
#include "7zCrc.h"
#include "Lzma2Dec.h"
#include "LzmaDec.h"

#define FN(n) Java_org_amigapocket_Native_##n
enum { NO_SPACE = 100, CANCELLED = 101, TOO_BIG = 102 }; // besides the SDK's own codes
#define MAX_IN_MEMORY (400u << 20)

static void* sz_alloc(ISzAllocPtr p, size_t n) { (void)p; return n ? malloc(n) : NULL; }
static void sz_free(ISzAllocPtr p, void* a) { (void)p; free(a); }
static const ISzAlloc mem = { sz_alloc, sz_free };

typedef struct { ISeekInStream vt; int fd; Int64 pos, size; } Input;

static SRes in_read(const ISeekInStream* p, void* buf, size_t* size)
{
	Input* s = (Input*)p;
	if (!*size) return SZ_OK;
	ssize_t n = pread64(s->fd, buf, *size, s->pos);
	if (n < 0) { *size = 0; return SZ_ERROR_READ; }
	s->pos += n;
	*size = (size_t)n;
	return SZ_OK;
}
static SRes in_seek(const ISeekInStream* p, Int64* pos, ESzSeek from)
{
	Input* s = (Input*)p;
	s->pos = *pos + (from == SZ_SEEK_CUR ? s->pos : from == SZ_SEEK_END ? s->size : 0);
	*pos = s->pos;
	return SZ_OK;
}

typedef struct { Input in; CLookToRead2 look; CSzArEx db; Byte* buf; } Seven;
#define LOOK (1 << 18)

static SRes seven_open(Seven* a, int fd)
{
	memset(a, 0, sizeof(*a));
	SzArEx_Init(&a->db);
	if (!g_CrcTable[1]) CrcGenerateTable();
	a->in.vt.Read = in_read; a->in.vt.Seek = in_seek;
	a->in.fd = fd;
	a->in.size = lseek64(fd, 0, SEEK_END);
	if (a->in.size < 0) return SZ_ERROR_READ;
	if (!(a->buf = malloc(LOOK))) return SZ_ERROR_MEM;
	LookToRead2_CreateVTable(&a->look, False);
	a->look.buf = a->buf; a->look.bufSize = LOOK; a->look.realStream = &a->in.vt;
	LookToRead2_Init(&a->look);
	return SzArEx_Open(&a->db, &a->look.vt, &mem, &mem);
}
static void seven_close(Seven* a) { SzArEx_Free(&a->db, &mem); free(a->buf); }

// One line of "index size crc name" per file, in UTF-16 as the names are. Folders and empty files are left out.
// A lone number without a line end is an error code.
JNIEXPORT jstring FN(sevenList)(JNIEnv* e, jclass c, jint fd)
{
	Seven a;
	SRes r = seven_open(&a, fd);
	jchar* out = NULL; size_t n = 0, cap = 0;
	for (UInt32 i = 0; r == SZ_OK && i < a.db.NumFiles; ++i)
	{
		UInt64 size = SzArEx_GetFileSize(&a.db, i);
		if (SzArEx_IsDir(&a.db, i) || !size) continue;
		size_t len = SzArEx_GetFileNameUtf16(&a.db, i, NULL); // with the 0 at the end
		if (n + len + 64 > cap)
		{
			jchar* q = realloc(out, (cap = (cap + len + 4096) * 2) * sizeof(jchar));
			if (!q) { r = SZ_ERROR_MEM; break; }
			out = q;
		}
		char num[64];
		int k = snprintf(num, sizeof(num), "%u %llu %u ", i, (unsigned long long)size, SzBitWithVals_Check(&a.db.CRCs, i) ? a.db.CRCs.Vals[i] : 0);
		for (int j = 0; j < k; ++j) out[n++] = (jchar)num[j];
		SzArEx_GetFileNameUtf16(&a.db, i, out + n);
		for (size_t j = 0; j + 1 < len; ++j, ++n) if (out[n] < 32) out[n] = '_';
		out[n++] = '\n';
	}
	seven_close(&a);
	jstring s = NULL;
	if (r == SZ_OK) s = !out ? (*e)->NewStringUTF(e, "") : n < 0x7fffffff ? (*e)->NewString(e, out, (jsize)n) : NULL;
	else { char t[16]; snprintf(t, sizeof(t), "%d", r); s = (*e)->NewStringUTF(e, t); }
	free(out);
	return s;
}

// Where the bytes of a solid block go: files follow each other, and only the wanted ones are written.
typedef struct
{
	JNIEnv* e; jclass c; jmethodID step;
	const CSzArEx* db;
	const int* fds;      // for every file of the archive, -1 when it is not wanted
	UInt32 file, last;   // the one being passed, and the last that is wanted
	UInt64 left;         // of this file
	UInt32 crc;
	UInt64 told;
} Sink;

static SRes sink_write(Sink* s, const Byte* p, size_t n)
{
	s->told += n;
	if (s->told >= (1 << 20) || n == 0)
	{
		jboolean go = (*s->e)->CallStaticBooleanMethod(s->e, s->c, s->step, (jlong)s->told);
		s->told = 0;
		if ((*s->e)->ExceptionCheck(s->e) || !go) return CANCELLED;
	}
	while (s->file <= s->last)
	{
		size_t k = n < s->left ? n : (size_t)s->left;
		int fd = s->fds[s->file];
		if (fd >= 0)
		{
			s->crc = CrcUpdate(s->crc, p, k);
			for (size_t at = 0; at < k; )
			{
				ssize_t w = write(fd, p + at, k - at);
				if (w <= 0) return NO_SPACE;
				at += (size_t)w;
			}
		}
		p += k; n -= k; s->left -= k;
		if (s->left) return SZ_OK;
		if (fd >= 0 && SzBitWithVals_Check(&s->db->CRCs, s->file) && CRC_GET_DIGEST(s->crc) != s->db->CRCs.Vals[s->file]) return SZ_ERROR_CRC;
		if (++s->file <= s->last) { s->left = SzArEx_GetFileSize(s->db, s->file); s->crc = CRC_INIT_VAL; }
	}
	return SZ_OK;
}

static SRes stream_folder(Seven* a, UInt32 f, const CSzFolder* fo, const Byte* props, Sink* s)
{
	const CSzCoderInfo* m = &fo->Coders[0];
	CLzma2Dec d2; CLzmaDec* d = &d2.decoder;
	Lzma2Dec_Construct(&d2);
	SRes r = SZ_OK;
	if (m->MethodID == 0x21) { if (m->PropsSize != 1) return SZ_ERROR_UNSUPPORTED; r = Lzma2Dec_Allocate(&d2, props[m->PropsOffset], &mem); if (r == SZ_OK) Lzma2Dec_Init(&d2); }
	else if (m->MethodID == 0x30101) { r = LzmaDec_Allocate(d, props + m->PropsOffset, m->PropsSize, &mem); if (r == SZ_OK) LzmaDec_Init(d); }
	if (r != SZ_OK) return r;

	const UInt64* at_pack = a->db.db.PackPositions + a->db.db.FoStartPackStreamIndex[f];
	UInt64 pack = at_pack[1] - at_pack[0]; // packed bytes still to be read
	a->in.pos = (Int64)(a->db.dataPos + at_pack[0]);
	UInt64 out_left = SzAr_GetFolderUnpackSize(&a->db.db, f);
	Byte* in = malloc(1 << 17); Byte* out = malloc(1 << 18);
	if (!in || !out) r = SZ_ERROR_MEM;
	size_t have = 0, at = 0;
	while (r == SZ_OK && s->file <= s->last)
	{
		if (at == have)
		{
			have = pack < (1 << 17) ? (size_t)pack : 1 << 17; at = 0;
			if (have) { r = in_read(&a->in.vt, in, &have); if (r == SZ_OK && !have) r = SZ_ERROR_INPUT_EOF; }
			if (r != SZ_OK) break;
			pack -= have;
		}
		if (m->MethodID == 0)
		{
			if (!have) { r = SZ_ERROR_INPUT_EOF; break; }
			r = sink_write(s, in, have); at = have;
			continue;
		}
		SizeT on = out_left < (1 << 18) ? (SizeT)out_left : 1 << 18, used = have - at;
		ELzmaStatus st;
		r = m->MethodID == 0x21 ? Lzma2Dec_DecodeToBuf(&d2, out, &on, in + at, &used, LZMA_FINISH_ANY, &st) : LzmaDec_DecodeToBuf(d, out, &on, in + at, &used, LZMA_FINISH_ANY, &st);
		at += used; out_left -= on;
		if (r == SZ_OK && !on && !used) r = SZ_ERROR_DATA; // it should have been done by now
		if (r == SZ_OK && on) r = sink_write(s, out, on);
	}
	free(in); free(out);
	LzmaDec_Free(d, &mem);
	return r;
}

// Unpacks the files with these indexes into these open files. Returns 0, an error of the SDK or one of the above.
JNIEXPORT jint FN(sevenExtract)(JNIEnv* e, jclass c, jint fd, jintArray jidx, jintArray jfds)
{
	Seven a;
	int* fds = NULL;
	SRes r = seven_open(&a, fd);
	if (r == SZ_OK && !(fds = malloc((a.db.NumFiles + 1) * sizeof(int)))) r = SZ_ERROR_MEM;
	if (r == SZ_OK)
	{
		memset(fds, 0xff, (a.db.NumFiles + 1) * sizeof(int));
		jsize n = (*e)->GetArrayLength(e, jidx);
		jint* idx = (*e)->GetIntArrayElements(e, jidx, NULL); jint* to = (*e)->GetIntArrayElements(e, jfds, NULL);
		for (jsize i = 0; i < n; ++i) if (idx[i] >= 0 && (UInt32)idx[i] < a.db.NumFiles) fds[idx[i]] = to[i]; else r = SZ_ERROR_PARAM;
		(*e)->ReleaseIntArrayElements(e, jidx, idx, JNI_ABORT); (*e)->ReleaseIntArrayElements(e, jfds, to, JNI_ABORT);
	}
	jmethodID step = (*e)->GetStaticMethodID(e, c, "step", "(J)Z");
	for (UInt32 f = 0; r == SZ_OK && f < a.db.db.NumFolders; ++f)
	{
		UInt32 from = a.db.FolderToFile[f], end = a.db.FolderToFile[f + 1];
		Sink s = { e, c, step, &a.db, fds, from, 0, 0, CRC_INIT_VAL, 0 };
		bool any = false;
		for (UInt32 i = from; i < end; ++i) if (fds[i] >= 0) { any = true; s.last = i; }
		if (!any) continue;
		s.left = SzArEx_GetFileSize(&a.db, from);
		CSzFolder fo;
		const Byte* props = a.db.db.CodersData + a.db.db.FoCodersOffsets[f];
		CSzData sd = { props, a.db.db.FoCodersOffsets[f + 1] - a.db.db.FoCodersOffsets[f] };
		if ((r = SzGetNextFolderItem(&fo, &sd)) != SZ_OK) break;
		UInt32 m = fo.Coders[0].MethodID;
		if (fo.NumCoders == 1 && (m == 0 || m == 0x21 || m == 0x30101)) { r = stream_folder(&a, f, &fo, props, &s); continue; }
		// filters in front of the packer, as 7-Zip uses for programs
		UInt64 size = SzAr_GetFolderUnpackSize(&a.db.db, f);
		if (size > MAX_IN_MEMORY) { r = TOO_BIG; break; }
		Byte* block = malloc((size_t)size + 1);
		if (!block) { r = SZ_ERROR_MEM; break; }
		LookToRead2_Init(&a.look);
		r = SzAr_DecodeFolder(&a.db.db, f, &a.look.vt, a.db.dataPos, block, (size_t)size, &mem);
		if (r == SZ_OK) r = sink_write(&s, block, (size_t)size);
		free(block);
	}
	free(fds);
	seven_close(&a);
	return r;
}
