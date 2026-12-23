/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.utils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

class InputStreamReaderTest {

    private InputStreamReader reader(String input) {
        return new InputStreamReader(
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
    }

    @Test
    void readsSurrogatePairOneCharAtATime() throws IOException {
        String input = "a\uD83D\uDE00OK";
        try (InputStreamReader reader = reader(input)) {
            char[] buf = {'-', '-'};
            StringBuilder result = new StringBuilder();
            while (reader.read(buf, 1, 1) != -1) {
                result.append(buf[1]);
            }
            assertEquals(input, result.toString());
            assertEquals('-', buf[0]);
        }
    }

    @Test
    void preservesOrderAcrossSingleAndBulkReads() throws IOException {
        String input = "\uD83D\uDE00OK";
        try (InputStreamReader reader = reader(input)) {
            char[] buf = new char[8];
            StringBuilder result = new StringBuilder();
            result.append((char) reader.read());
            assertEquals(0, reader.read(buf, 0, 0));
            int count;
            while ((count = reader.read(buf, 0, buf.length)) != -1) {
                result.append(buf, 0, count);
            }
            assertEquals(input, result.toString());
            assertEquals(-1, reader.read());
        }
    }

    @Test
    void readyIncludesPendingSurrogate() throws IOException {
        String input = "OK\uD83D\uDE00";
        try (InputStreamReader reader = reader(input)) {
            StringBuilder result = new StringBuilder();
            while (reader.ready()) {
                result.append((char) reader.read());
            }
            assertEquals(input, result.toString());
        }
    }

    @Test
    void readsSingleCharsAndEndOfStream() throws IOException {
        try (InputStreamReader reader = reader("a\u20AC")) {
            char[] buf = new char[1];
            assertEquals(1, reader.read(buf, 0, 1));
            assertEquals('a', buf[0]);
            assertEquals(1, reader.read(buf, 0, 1));
            assertEquals('\u20AC', buf[0]);
            assertEquals(-1, reader.read(buf, 0, 1));
        }
    }

    @Test
    void readsBothSurrogatesInOneBulkRead() throws IOException {
        try (InputStreamReader reader = reader("\uD83D\uDE00")) {
            char[] buf = new char[8];
            assertEquals(0, reader.read(buf, 0, 0));
            assertEquals(2, reader.read(buf, 0, buf.length));
            assertEquals("\uD83D\uDE00", new String(buf, 0, 2));
            assertEquals(-1, reader.read(buf, 0, buf.length));
        }
    }

    @Test
    void keepsPendingNoncharacter() throws IOException {
        // Both malformed bytes are replaced in one decoding step, so the second U+FFFF is kept for the next read.
        byte[] input = {(byte) 0xE0, (byte) 0x80, 'A'};

        StringBuilder singleReads = new StringBuilder();
        try (InputStreamReader reader = new InputStreamReader(new ByteArrayInputStream(input), noncharacterDecoder())) {
            int c;
            while ((c = reader.read()) != -1) {
                singleReads.append((char) c);
            }
        }

        StringBuilder arrayReads = new StringBuilder();
        try (InputStreamReader reader = new InputStreamReader(new ByteArrayInputStream(input), noncharacterDecoder())) {
            char[] buf = new char[1];
            while (reader.read(buf, 0, 1) != -1) {
                arrayReads.append(buf[0]);
            }
        }

        assertAll(
                () -> assertEquals("\uFFFF\uFFFFA", singleReads.toString(), "read()"),
                () -> assertEquals("\uFFFF\uFFFFA", arrayReads.toString(), "read(buf, 0, 1)"));
    }

    private CharsetDecoder noncharacterDecoder() {
        return StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .replaceWith("\uFFFF");
    }
}
