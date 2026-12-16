/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.jansi.io;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.jline.jansi.AnsiColors;
import org.jline.jansi.AnsiMode;
import org.jline.jansi.AnsiType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AnsiOutputStreamTest {

    private static String strip(String input) throws IOException {
        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        final AnsiOutputStream ansiOutput = new AnsiOutputStream(
                baos,
                null,
                AnsiMode.Strip,
                null,
                AnsiType.Emulation,
                AnsiColors.TrueColor,
                StandardCharsets.UTF_8,
                null,
                null,
                false);
        ansiOutput.write(input.getBytes(StandardCharsets.UTF_8));
        ansiOutput.flush();
        return baos.toString();
    }

    @Test
    void canHandleSgrsWithMultipleOptions() throws IOException {
        assertEquals(
                "banana_1  | 19:59:14.353 [debug] A message\n",
                strip("\u001B[33mbanana_1  |\u001B[0m 19:59:14.353\u001B[0;38m [debug] A message\u001B[0m\n"));
    }

    @Test
    void stripsOperatingSystemCommandLongerThanTheBuffer() throws IOException {
        final String title = "x".repeat(200);
        assertEquals("after", strip("\u001B]0;" + title + "\u0007after"));
        assertEquals("after", strip("\u001B]0;" + title + "\u001B\\after"));
    }

    @Test
    void stripsStringSequenceThatOverflowsOnTheStringTerminator() throws IOException {
        // the buffer fills on the ESC of the ESC \ terminator, not on the title
        final String boundary = "x".repeat(95);
        assertEquals("after", strip("\u001B]0;" + boundary + "\u001B\\after"));
        // and that ESC does not have to be the start of a well-formed ST
        assertEquals("after", strip("\u001B]0;" + boundary + "\u001BQhidden\u0007after"));
    }

    @Test
    void keepsStrippingAnOversizedStringSequenceAcrossAnEmbeddedEscape() throws IOException {
        // ESC Q is neither BEL nor ST, so the sequence is still open
        assertEquals("after", strip("\u001B]0;" + "x".repeat(200) + "\u001BQhidden\u0007after"));
        assertEquals("after", strip("\u001B]0;" + "x".repeat(200) + "\u001B\u001B\\after"));
    }

    @Test
    void stripsControlSequenceLongerThanTheBuffer() throws IOException {
        assertEquals("after", strip("\u001B[2;" + "0;".repeat(60) + "0Jafter"));
    }

    @Test
    void keepsStrippingAfterAnOversizedSequence() throws IOException {
        assertEquals("ab", strip("a\u001B]0;" + "x".repeat(200) + "\u0007\u001B[31mb"));
    }

    @Test
    void uninstallStillWritesItsResetAfterAnUnterminatedOversizedSequence() throws IOException {
        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        final AnsiOutputStream ansiOutput = new AnsiOutputStream(
                baos,
                null,
                AnsiMode.Strip,
                null,
                AnsiType.Emulation,
                AnsiColors.TrueColor,
                StandardCharsets.UTF_8,
                null,
                null,
                true);
        ansiOutput.write(("\u001B]0;" + "x".repeat(96)).getBytes(StandardCharsets.UTF_8));
        ansiOutput.uninstall();
        assertEquals("\u001B[0m", baos.toString());
    }
}
