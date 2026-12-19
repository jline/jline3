/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.reader.impl;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.UserInterruptException;
import org.jline.reader.Widget;
import org.jline.terminal.Attributes;
import org.jline.terminal.Size;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.terminal.impl.DumbTerminal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that the thread interrupt flag is cleared after a
 * {@link UserInterruptException} is thrown from {@link LineReader#readLine()}.
 *
 * @see <a href="https://github.com/jline/jline3/issues/2039">#2039</a>
 */
class LineReaderInterruptTest {

    private static final byte CTRL_C = 0x03;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final long INPUT_DELAY_MS = 200;

    @Test
    void oneCtrlCInterruptsOnlyOneLine() throws Exception {
        assertInterrupt("abc", CTRL_C, false);
    }

    @Test
    void interruptDuringUnterminatedPastePreservesFollowingInput() throws Exception {
        assertInterrupt("abc\033[200~pasted", CTRL_C, false);
    }

    @Test
    void interruptDuringViSearchPreservesFollowingInput() throws Exception {
        assertInterrupt("abc\033/search", CTRL_C, true);
    }

    @Test
    void interruptCharacterChangedAfterReaderConstruction() throws Exception {
        assertInterrupt("abc", 7, false);
    }

    @Test
    void consecutiveInterruptsInBufferedPaste() throws Exception {
        assertInterrupt("abc\033[200~pasted", 7, false, 2);
    }

    @Test
    void configuredInterruptPrefixesReachTheirWidgets() throws Exception {
        byte[] keys = "a\003xb\030\003c\n".getBytes(StandardCharsets.US_ASCII);
        try (Terminal terminal =
                new DumbTerminal("test", "ansi", new ByteArrayInputStream(keys), new ByteArrayOutputStream(), null) {
                    @Override
                    public Attributes enterRawMode() {
                        Attributes saved = super.enterRawMode();
                        raiseSoftwareSignal(Signal.INT, CTRL_C);
                        raiseSoftwareSignal(Signal.INT, CTRL_C);
                        return saved;
                    }
                }) {
            Attributes attr = terminal.getAttributes();
            attr.setControlChar(Attributes.ControlChar.VINTR, CTRL_C);
            terminal.setAttributes(attr);
            LineReader reader = LineReaderBuilder.builder().terminal(terminal).build();
            var keysMap = reader.getKeyMaps().get(LineReader.MAIN);
            keysMap.unbind("\003");
            Widget insert = () -> {
                reader.getBuffer().write("#");
                return true;
            };
            keysMap.bind(insert, "\003x", "\030\003");
            assertEquals("a#b#c", reader.readLine());
        }
    }

    private void assertInterrupt(String prefix, int vintr, boolean vi) throws Exception {
        assertInterrupt(prefix, vintr, vi, 1);
    }

    private void assertInterrupt(String prefix, int vintr, boolean vi, int count) throws Exception {
        String interrupts = Character.toString((char) vintr).repeat(count);
        byte[] keys = (prefix + interrupts + "ok\n").getBytes(StandardCharsets.US_ASCII);
        ByteArrayInputStream sequence = new ByteArrayInputStream(keys);
        try (Terminal terminal = new DumbTerminal("test", "ansi", sequence, new ByteArrayOutputStream(), null) {
            @Override
            public Attributes enterRawMode() {
                Attributes saved = super.enterRawMode();
                if (sequence.available() == keys.length) {
                    // A single buffered read may announce VINTR before the nested read begins.
                    for (int i = 0; i < count; i++) {
                        raiseSoftwareSignal(Signal.INT, saved.getControlChar(Attributes.ControlChar.VINTR));
                    }
                    assertFalse(Thread.interrupted(), "The reader will handle the input byte");
                    raise(Signal.INT);
                    assertTrue(Thread.interrupted(), "A standalone signal still interrupts the reader");
                }
                return saved;
            }
        }) {
            Attributes attr = terminal.getAttributes();
            attr.setControlChar(Attributes.ControlChar.VINTR, CTRL_C);
            terminal.setAttributes(attr);
            LineReader reader = LineReaderBuilder.builder().terminal(terminal).build();
            if (vi) {
                reader.getKeyMaps().put(LineReader.MAIN, reader.getKeyMaps().get(LineReader.VIINS));
            }
            if (vintr == 7) {
                // A synthetic Ctrl+G runs SEND_BREAK, not the real input's pending interrupt.
                reader.runMacro("before\007");
            }
            attr.setControlChar(Attributes.ControlChar.VINTR, vintr);
            terminal.setAttributes(attr);
            UserInterruptException ex = assertThrows(UserInterruptException.class, () -> reader.readLine());
            assertEquals("abc", ex.getPartialLine());
            for (int i = 1; i < count; i++) {
                assertThrows(UserInterruptException.class, () -> reader.readLine());
            }
            assertEquals("ok", reader.readLine());
        }
    }

    /**
     * Pressing Ctrl-C during readLine() should throw UserInterruptException
     * and leave the thread's interrupt flag clear so that a subsequent
     * readLine() call works without requiring Thread.interrupted() first.
     *
     * <p>Exercise an explicit signal followed by a separate input byte.
     * The terminal does not synthesize a signal for this byte in raw mode.
     */
    @Test
    void interruptFlagClearedAfterUserInterrupt() throws Exception {
        assertTimeoutPreemptively(TIMEOUT, () -> {
            PipedInputStream in = new PipedInputStream();
            PipedOutputStream feeder = new PipedOutputStream(in);

            Terminal terminal = TerminalBuilder.builder()
                    .type("ansi")
                    .streams(in, new ByteArrayOutputStream())
                    .build();
            terminal.setSize(Size.of(80, 24));

            try (terminal) {
                LineReader reader =
                        LineReaderBuilder.builder().terminal(terminal).build();

                // Send Ctrl-C after a short delay to allow readLine() to
                // enter raw mode and install the INT signal handler.
                Thread sender = new Thread(
                        () -> {
                            try {
                                TimeUnit.MILLISECONDS.sleep(INPUT_DELAY_MS);
                                terminal.raise(Terminal.Signal.INT);
                                feeder.write(CTRL_C);
                                feeder.flush();
                                // Keep thread alive so PipedInputStream doesn't
                                // raise "Write end dead".
                                Thread.sleep(Long.MAX_VALUE);
                            } catch (InterruptedException ok) {
                                // Expected: sender.interrupt() in the finally block
                                // terminates this thread after the test completes.
                            } catch (Exception e) {
                                // IOException from feeder.write — test will fail
                                // on its own via the readLine() timeout.
                            }
                        },
                        "ctrl-c-sender");
                sender.setDaemon(true);
                sender.start();

                try {
                    assertThrows(UserInterruptException.class, () -> reader.readLine());

                    assertFalse(
                            Thread.currentThread().isInterrupted(),
                            "Thread interrupt flag should be clear after " + "UserInterruptException (see #2039)");
                } finally {
                    sender.interrupt();
                }
            }
        });
    }
}
