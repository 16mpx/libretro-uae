package org.amigapocket

/** What is printed on the keys. The Amiga itself decides what a key types, by the keymap chosen in Workbench. */
object KeyLegends {
    val NAMES = listOf("US", "UK", "German", "French", "Italian", "Spanish", "Swedish and Finnish", "Danish", "Norwegian")

    private const val ROWS = "`1234567890-=\\ qwertyuiop[] asdfghjkl;'# <zxcvbnm,./"
    /** Unshifted and shifted legends in the order of ROWS, letters once. */
    private val RAW = listOf(
        "`~ 1! 2@ 3# 4$ 5% 6^ 7& 8* 9( 0) -_ =+ \\| Q W E R T Y U I O P [{ ]} A S D F G H J K L ;: '\" - - Z X C V B N M ,< .> /?",
        "`~ 1! 2\" 3£ 4$ 5% 6^ 7& 8* 9( 0) -_ =+ \\| Q W E R T Y U I O P [{ ]} A S D F G H J K L ;: '@ #~ <> Z X C V B N M ,< .> /?",
        "`~ 1! 2\" 3§ 4$ 5% 6& 7/ 8( 9) 0= ß? '` \\| Q W E R T Z U I O P Ü +* A S D F G H J K L Ö Ä #^ <> Y X C V B N M ,; .: -_",
        "`~ &1 é2 \"3 '4 (5 §6 è7 !8 ç9 à0 )° -_ \\| A Z E R T Y U I O P ^¨ $* Q S D F G H J K L M ù% `£ <> W X C V B N ,? ;. :/ =+",
        "`~ 1! 2\" 3£ 4$ 5% 6& 7/ 8( 9) 0= '? ì^ \\| Q W E R T Y U I O P èé +* A S D F G H J K L òç à° ù§ <> Z X C V B N M ,; .: -_",
        "`~ 1! 2\" 3· 4$ 5% 6& 7/ 8( 9) 0= '? ¡¿ \\| Q W E R T Y U I O P `^ +* A S D F G H J K L Ñ '¨ ç} <> Z X C V B N M ,; .: -_",
        "`~ 1! 2\" 3# 4$ 5% 6& 7/ 8( 9) 0= +? '` \\| Q W E R T Y U I O P Å ¨^ A S D F G H J K L Ö Ä '* <> Z X C V B N M ,; .: -_",
        "`~ 1! 2\" 3# 4$ 5% 6& 7/ 8( 9) 0= +? '` \\| Q W E R T Y U I O P Å ¨^ A S D F G H J K L Æ Ø '* <> Z X C V B N M ,; .: -_",
        "`~ 1! 2\" 3# 4$ 5% 6& 7/ 8( 9) 0= +? '` \\| Q W E R T Y U I O P Å ¨^ A S D F G H J K L Ø Æ '* <> Z X C V B N M ,; .: -_",
    )
    val maps: List<Map<Int, String>> by lazy {
        val codes = ROWS.filter { it != ' ' }.map { it.code }
        RAW.map { r -> codes.zip(r.split(' ')).filter { it.second != "-" }.toMap() }
    }
    val current get() = maps[Store.num("legends", 1).coerceIn(0, maps.size - 1)]
}
