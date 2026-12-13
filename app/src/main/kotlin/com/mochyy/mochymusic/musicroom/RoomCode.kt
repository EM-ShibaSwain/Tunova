// RoomCode.kt
// the 6-character code a Music Room is joined with; the relay (server/music-room) makes them from the same alphabet

package com.mochyy.mochymusic.musicroom

object RoomCode {
    const val Length = 6

    // no 0/O or 1/I/L, so a code read off a screen or said out loud can't be mistyped
    const val Alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    /** what someone typed, cleaned for the code box: capitals, only characters a code can have, at most 6 */
    fun clean(input: String): String = input.uppercase().filter { it in Alphabet }.take(Length)

    /** a full, valid code, or null */
    fun normalize(input: String): String? = clean(input).takeIf { it.length == Length }
}
