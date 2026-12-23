package com.fetch.feature.intro

/**
 * The intro's skull as a grid of LED cells, drawn by hand for Fetch: tall cranium, thin
 * angry eyes, two slit nostrils, cheekbones, and a separate jaw whose teeth bite between
 * the upper ones and drop away when it laughs.
 *
 * [LEFT] is the left half only and is mirrored, so to change the skull edit the picture:
 * `#` is the head, `J` the jaw and `.` is empty. Keep at least one empty cell between
 * head and jaw, or the mouth has no line when it is closed.
 */
internal object SkullMask {
    const val COLS = 52
    const val ROWS = 76
    const val EMPTY = 0
    const val HEAD = 1
    const val JAW = 2

    /** Centre of each eye socket, in cells, for the glitch blocks that like to sit there. */
    const val EYE_ROW = 35f
    const val EYE_COL_L = 13.5f
    const val EYE_COL_R = COLS - EYE_COL_L

    private val LEFT = """
        ...................#######
        ................##########
        ..............############
        ............##############
        ..........################
        .........#################
        ........##################
        .......###################
        ......####################
        .....#####################
        ....######################
        ....######################
        ...#######################
        ...#######################
        ..########################
        ..########################
        .#########################
        .#########################
        .#########################
        ##########################
        ##########################
        ##########################
        ##########################
        ##########################
        ##########################
        ##########################
        ##########################
        ##########################
        ##########################
        ##########################
        #########..###############
        ########....##############
        ########......############
        ########........##########
        .#######..........########
        .#######............######
        .#######..............####
        ..######...............###
        ..#######.............####
        .#########################
        .#########################
        .#########################
        .#########################
        .#########################
        .#######################.#
        ..#####################..#
        ..####################...#
        ...###################...#
        ....#################....#
        ......###############....#
        ........#############....#
        .........#############..##
        ..........################
        .......JJ.################
        .......JJ..###############
        .......JJ..###############
        .......JJJ.###############
        .......JJJ..###.##########
        .......JJJ..###..####.####
        .......JJJJ..##..####.####
        .......JJJJJ.....####..###
        .......JJJJJJ.....###..###
        .......JJJJJJ..J.......###
        .......JJJJJJ.JJJ.........
        .......JJJJJJJJJJ..JJ.....
        .......JJJJJJJJJJ.JJJJ..JJ
        .......JJJJJJJJJJ.JJJJ..JJ
        ........JJJJJJJJJJJJJJ.JJJ
        ..........JJJJJJJJJJJJ.JJJ
        ............JJJJJJJJJJJJJJ
        ..............JJJJJJJJJJJJ
        ................JJJJJJJJJJ
        ..................JJJJJJJJ
        ....................JJJJJJ
        ......................JJJJ
        ........................JJ
    """.trimIndent().lines()

    /** [row][col] -> [EMPTY], [HEAD] or [JAW]. */
    val cells: Array<IntArray> = Array(ROWS) { r ->
        IntArray(COLS) { c ->
            when (LEFT[r][if (c < COLS / 2) c else COLS - 1 - c]) {
                '#' -> HEAD
                'J' -> JAW
                else -> EMPTY
            }
        }
    }
}
