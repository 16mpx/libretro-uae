# Amiga Pocket

An Android app built around the PUAE core. It emulates the A500, A500+, A600, A1200, A2000, A4000, CDTV and CD32
in portrait and landscape, with the Amiga keyboard, a joystick or CD32 pad, a keypad and a two-button mouse.
It needs a 64-bit ARM device with Android 6.0 or newer, and fits tablets and phones.
The design comes from ST Pocket, the app for the hatariB core.

- **Kickstart:** AROS, a free replacement, is built in. Commodore's Kickstart ROMs are not included. Add your own under
  *Kickstart*, one by one or by choosing a folder: the app looks through the folder and its subfolders and recognises
  each ROM by its contents, whatever its name is. Zipped ROMs and Amiga Forever ROMs with their `rom.key` work too.
- **Floppy disks:** ADF, ADZ, DMS, FDI, RAW, IPF, M3U, ZIP and 7Z, in DF0 to DF3. IPF also needs `capsimg.so`, which its licence
  does not let us bundle; add it in the settings.
- **Hard drives and games:** HDF, HDZ and folders, WHDLoad games as LHA or SLAVE, and `.uae` files.
- **Big ZIP and 7Z collections:** under *Library* or any drive, tap *Open a ZIP or 7Z and choose from it* and pick the
  file once. It stays where it is and in the library, and the app shows what is in it: folders, a search, and archives
  inside the archive. Only the disk you tap is unpacked, as a copy in the app, so the Amiga can save on it. *Choose
  several* makes a set of the disks of one game. 7Z files packed with PPMd or a password can't be opened.
- **Several hard drives at once:** under *Hard drive*, tap *Use files where they are*, pick all the images together and
  put them in order: the first becomes DH0, the next DH1 and so on. An M3U file with one image name per line works too,
  picked together with its images or from its folder. Only the list is stored in the app, never the images.
- **WHDLoad helper:** the core starts games that come without a system through a small helper drive. The app leaves the
  helper out when a hard drive has its own `S/Startup-Sequence`, so that system starts exactly as it does on an Amiga.
- **CDs:** CUE, CCD, MDS, NRG, ISO and CHD.
- **Files where they are:** hard drives, CDs and disks can be used from their own folder, also on an SD card, or be
  copied into the app.
- **Controls:** buttons can be moved and resized (*menu > Move buttons*). A finger on the picture is a trackpad,
  or a light gun or light pen when one is chosen in *Settings*.
- **Settings:** every option of the core is listed under the core's own categories. Every Amiga on the first
  screen, and every version of it, keeps its own System, Video, Audio and Media settings, and what is in its drives.
  The controls, button mapping, picture filter and volume are shared.

**Download:** [Amiga-Pocket-1.5.apk](release/Amiga-Pocket-1.5.apk)

## Known limits

- AROS cannot replace every Kickstart. It does not start on the A500 with 512 KB or the CD32 with Fast RAM, it hangs on
  the A500, A500+ and A2000 with more than two floppy drives, and many games need the real Kickstart.
- WHDLoad games usually need real Kickstart ROMs.
- *Keep my session* is skipped when the saved state would be larger than 64 MB. *Save state* still works then.
- Picasso96, the A2065 network card, bsdsocket and the JIT compiler are not available.

## Building

You need JDK 17 or newer, make, CMake 3.18 or newer, and the Android SDK with platform 36, build-tools 36.0.0 and NDK 28.2.13676358.

    export ANDROID_HOME=/path/to/sdk
    ./buildcore.sh               # builds the core for 64-bit ARM
    ./gradlew assembleRelease    # app/build/outputs/apk/release/app-release.apk

To test in an emulator on a PC, build that core too and name it:

    ./buildcore.sh x86_64
    ./gradlew assembleRelease -Pabis=x86_64

Without a `signing.properties` file the APK is signed with your debug key. To use your own key, create
`signing.properties` in this folder. Git ignores it, and it should stay out of the repository:

    file=/path/to/release.jks
    password=...
    alias=...

An update only installs over an existing copy when both are signed with the same key.

## Where things are

| Path | What it does |
| --- | --- |
| `app/src/main/cpp/front.c` | Loads the core, draws its picture and passes on sound, input, disks and files |
| `app/src/main/cpp/seven.c` | Lists and unpacks 7Z files, with the core's own LZMA SDK in `../deps/7zip` |
| `app/src/main/java/org/amigapocket/Archive.kt` | Reads ZIP and 7Z files; `ArchiveActivity.kt` is the screen that looks through them |
| `app/src/main/java/org/amigapocket/Sd.kt` | Reads and writes files that are used where they are, through Android's document provider |
| `app/src/main/java/org/amigapocket/` | The app itself |
| `../libretro/libretro-core.c` | `retro_ext_*`: extra functions the core exports for the app, such as the four floppy drives |

The app is under the same licence as the core, the GNU GPL version 2.
