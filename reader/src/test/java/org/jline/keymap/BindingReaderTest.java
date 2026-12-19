/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.keymap;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOError;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

import org.jline.reader.Binding;
import org.jline.reader.Reference;
import org.jline.reader.impl.ReaderTestSupport.EofPipedInputStream;
import org.jline.terminal.Size;
import org.jline.terminal.Terminal;
import org.jline.terminal.impl.DumbTerminal;
import org.jline.utils.NonBlocking;
import org.jline.utils.NonBlockingPumpReader;
import org.jline.utils.NonBlockingReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BindingReaderTest {

    protected Terminal terminal;
    protected EofPipedInputStream in;
    protected ByteArrayOutputStream out;

    @BeforeEach
    void setUp() throws Exception {
        in = new EofPipedInputStream();
        out = new ByteArrayOutputStream();
        terminal = new DumbTerminal("dumb", "dumb", in, out, StandardCharsets.UTF_8);
        terminal.setSize(Size.of(160, 80));
    }

    @AfterEach
    void tearDown() throws IOException {
        if (terminal != null) {
            terminal.close();
        }
    }

    @Test
    void testBindingReaderNoUnicode() {
        in.setIn(new ByteArrayInputStream("\uD834\uDD21abc".getBytes(StandardCharsets.UTF_8)));
        BindingReader reader = new BindingReader(terminal.reader());
        KeyMap<Binding> keyMap = new KeyMap<>();
        keyMap.bind(new Reference("foo"), "b");
        assertEquals(new Reference("foo"), reader.readBinding(keyMap));
        assertEquals("b", reader.getLastBinding());
        assertNull(reader.readBinding(keyMap));
    }

    @Test
    void testBindingReaderUnicode() {
        in.setIn(new ByteArrayInputStream("\uD834\uDD21abc".getBytes(StandardCharsets.UTF_8)));
        BindingReader reader = new BindingReader(terminal.reader());
        KeyMap<Binding> keyMap = new KeyMap<>();
        keyMap.setUnicode(new Reference("insert"));
        keyMap.bind(new Reference("foo"), "b");
        assertEquals(new Reference("insert"), reader.readBinding(keyMap));
        assertEquals("\uD834\uDD21", reader.getLastBinding());
        assertEquals(new Reference("foo"), reader.readBinding(keyMap));
        assertEquals("b", reader.getLastBinding());
        assertNull(reader.readBinding(keyMap));
    }

    @Test
    void bufferedPastePreservesSupplementaryCharactersAndFollowingKeys() {
        String text = "a".repeat(30) + "\uD834\uDD21";
        in.setIn(new ByteArrayInputStream((text + "endX").getBytes(StandardCharsets.UTF_8)));
        BindingReader reader = new BindingReader(terminal.reader());
        assertEquals(text, reader.readStringUntil("end"));
        assertEquals('X', reader.peekCharacter(100));
        assertEquals('X', reader.readCharacter());
    }

    @Test
    void peekAtSupplementaryCharacterAcrossPasteBoundary() throws IOException {
        for (int length : new int[] {27, 28}) {
            String prefix = "a".repeat(length);
            String text = prefix + "end\uD83D\uDE03Z";
            try (NonBlockingReader input = NonBlocking.nonBlocking("paste", new StringReader(text))) {
                BindingReader reader = new BindingReader(input);
                assertEquals(prefix, reader.readStringUntil("end"));
                assertEquals(0x1F603, reader.peekCharacter(1000));
                assertEquals(0x1F603, reader.peekCharacter(1000));
                assertEquals(0x1F603, reader.readCharacter());
                assertEquals('Z', reader.readCharacter());
            }
        }
    }

    @Test
    void timedPeekPreservesBufferedHighSurrogate() throws IOException {
        try (NonBlockingPumpReader input = NonBlocking.nonBlockingPumpReader()) {
            input.getWriter().write("abcend\uD83D");
            BindingReader reader = new BindingReader(input);
            assertEquals("abc", reader.readStringUntil("end"));
            assertEquals(NonBlockingReader.READ_EXPIRED, reader.peekCharacter(1));
            input.getWriter().write("\uDE03Z");
            assertEquals(0x1F603, reader.peekCharacter(1000));
            assertEquals(0x1F603, reader.readCharacter());
            assertEquals('Z', reader.readCharacter());
        }
    }

    @Test
    void pasteTerminatorPrecedesIncompleteSurrogateAndEof() throws IOException {
        try (NonBlockingReader input = NonBlocking.nonBlocking("paste", new StringReader("abcendX\uD834"))) {
            BindingReader reader = new BindingReader(input);
            assertEquals("abc", reader.readStringUntil("end"));
            assertEquals('X', reader.readCharacter());
            assertEquals(0xD834, reader.readCharacterBuffered());
            assertEquals(-1, reader.readCharacterBuffered());
            assertEquals(-1, reader.readCharacter());
        }
    }

    @Test
    void bufferedSurrogatesDoNotConsumeUnrelatedKeys() throws IOException {
        String text = "a".repeat(31) + "\uD834\uDD21";
        try (NonBlockingReader input = NonBlocking.nonBlocking("paste", new StringReader(text + "\uD834endX"))) {
            BindingReader reader = new BindingReader(input);
            assertEquals(text + "\uD834", reader.readStringUntil("end"));
            assertEquals('X', reader.readCharacter());
        }
    }

    @Test
    void pasteInterruptPrecedesBufferedTailAndEof() throws IOException {
        try (NonBlockingReader input = NonBlocking.nonBlocking("paste", new StringReader("abc\003X\uD834"))) {
            BindingReader reader = new BindingReader(input) {
                @Override
                protected boolean isInterrupt(int ch) {
                    return ch == 3;
                }
            };
            IOError error = assertThrows(IOError.class, () -> reader.readStringUntil("end"));
            assertTrue(error.getCause() instanceof InterruptedIOException);
            assertEquals('X', reader.peekCharacter(100));
            assertEquals('X', reader.readCharacterBuffered());
            assertEquals(0xD834, reader.readCharacter());
            assertEquals(-1, reader.readCharacterBuffered());
        }
    }

    @Test
    void testBindingReaderReadString() {
        in.setIn(new ByteArrayInputStream("\uD834\uDD21abc0123456789defg".getBytes(StandardCharsets.UTF_8)));
        BindingReader reader = new BindingReader(terminal.reader());
        String str = reader.readStringUntil("fg");
        assertEquals("\uD834\uDD21abc0123456789de", str);
    }
}
