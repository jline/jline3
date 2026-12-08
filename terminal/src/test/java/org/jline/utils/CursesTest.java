/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.utils;

import java.util.concurrent.atomic.AtomicReference;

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
    void testDynamicVariablesAreLocalToTheExpansion() {
        // %Pa stores the parameter in dynamic variable 'a', %ga reads it back
        assertEquals("5", Curses.tputs("%p1%Pa%ga%d", 5));
        // 'a' belonged to the expansion above; this one never writes it, so it must
        // read as unset (0) rather than hand back the previous expansion's parameter
        assertEquals("0", Curses.tputs("%ga%d"));
    }

    @Test
    void testStaticVariablesAreNotSharedBetweenThreads() throws InterruptedException {
        Curses.tputs("%p1%PA", 7);
        assertEquals("7", Curses.tputs("%gA%d"));

        AtomicReference<String> other = new AtomicReference<>();
        Thread thread = new Thread(() -> other.set(Curses.tputs("%gA%d")));
        thread.start();
        thread.join();

        assertEquals("0", other.get());
    }

    @Test
    void testControlChars() {
        // ^H = BS (backspace, 0x08)
        assertEquals("\u0008", Curses.tputs("^H"));
        // ^? = DEL (127, 0x7F) — special case; must not produce '\uFFFF'
        assertEquals("\u007f", Curses.tputs("^?"));
    }
}
