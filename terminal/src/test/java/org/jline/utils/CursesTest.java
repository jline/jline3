/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests for the Curses utility class.
 */
class CursesTest {

    @Test
    void testTputs() {

        assertEquals("{\033[3;4r", Curses.tputs("\\173\\E[%i%p1%d;%p2%dr", 2, 3));
    }

    @Test
    void testInitc() {

        assertEquals(
                "\033]4;123;rgb:3F/00/22\033\\",
                Curses.tputs(
                        "\\E]4;%p1%d;rgb\\:%p2%{255}%*%{1000}%/%2.2X/%p3%{255}%*%{1000}%/%2.2X/%p4%{255}%*%{1000}%/%2.2X\\E\\\\",
                        123, 0xfa, 0x00, 0x89));
    }

    @Test
    void testControlChars() {
        // ^H = BS (backspace, 0x08)
        assertEquals("\u0008", Curses.tputs("^H"));
        // ^? = DEL (127, 0x7F) — special case; must not produce '\uFFFF'
        assertEquals("\u007f", Curses.tputs("^?"));
    }

    @Test
    void testBackslashEscapes() {
        assertEquals("\033\033\n\r\t\b\f :^\\", Curses.tputs("\\e\\E\\n\\r\\t\\b\\f\\s\\:\\^\\\\"));
    }

    @Test
    void testConditionalWithElseIf() {
        // setaf of xterm-256color: %? c1 %t b1 %e c2 %t b2 %e b3 %;
        String setaf = "\\E[%?%p1%{8}%<%t3%p1%d%e%p1%{16}%<%t9%p1%{8}%-%d%e38;5;%p1%d%;m";
        assertEquals("\033[31m", Curses.tputs(setaf, 1));
        assertEquals("\033[91m", Curses.tputs(setaf, 9));
        assertEquals("\033[38;5;200m", Curses.tputs(setaf, 200));
    }

    @Test
    void testConditionalWithElseIfChain() {
        // setb of xterm: four conditions and a final else
        String setb = "\\E[4%?%p1%{1}%=%t4%e%p1%{3}%=%t6%e%p1%{4}%=%t1%e%p1%{6}%=%t3%e%p1%d%;m";
        assertEquals("\033[44m", Curses.tputs(setb, 1));
        assertEquals("\033[46m", Curses.tputs(setb, 3));
        assertEquals("\033[41m", Curses.tputs(setb, 4));
        assertEquals("\033[43m", Curses.tputs(setb, 6));
        assertEquals("\033[45m", Curses.tputs(setb, 5));
    }

    @Test
    void testConditionalSkipsNumberOfBranchNotChosen() {
        assertEquals("-", Curses.tputs("%?%p1%t%p2%d%e-%;", 0, 7));
        assertEquals("7", Curses.tputs("%?%p1%t%p2%d%e-%;", 1, 7));
    }

    @Test
    void testConditionalSkipsEscapesOfBranchNotChosen() {
        // sgr of screen ends with %?%p9%t\\016%e\\017%;
        assertEquals("\016", Curses.tputs("%?%p1%t\\016%e\\017%;", 1));
        assertEquals("\017", Curses.tputs("%?%p1%t\\016%e\\017%;", 0));
        assertEquals("b", Curses.tputs("%?%p1%ta\\n%eb%;", 0));
    }

    @Test
    void testConditionalSkipsIncrementOfBranchNotChosen() {
        assertEquals("5", Curses.tputs("%?%p1%t%e%i%;%p1%d", 5));
        assertEquals("1", Curses.tputs("%?%p1%t%e%i%;%p1%d", 0));
    }
}
