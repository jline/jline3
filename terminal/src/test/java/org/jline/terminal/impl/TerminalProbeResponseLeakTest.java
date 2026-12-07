/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;

import org.jline.terminal.Terminal.Mode;
import org.jline.terminal.spi.SystemStream;
import org.jline.utils.NonBlockingReader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests for the grapheme-cluster / DA1 probe leaking its response to
 * the console.
 *
 * <p>On native (FFM/JNI) system terminals the probe runs with VMIN=0/VTIME=0,
 * so a slave-tty {@code read()} that finds no data yet returns zero bytes --
 * which {@code FileInputStream} surfaces as a spurious EOF ({@code -1}) even
 * though the terminal's reply is merely still in flight (even a sub-millisecond
 * round trip loses the race against the non-blocking read). The probe read
 * loops used to abort on that first negative result, give up, restore
 * cooked-mode/echo, and let the late-arriving reply echo to the console. They
 * must instead keep polling until the probe deadline.</p>
 *
 * @see AbstractTerminal#readProbeChar(NonBlockingReader, long)
 */
class TerminalProbeResponseLeakTest {

    /**
     * A {@link NonBlockingReader} that replays a fixed script of return values,
     * reproducing the spurious EOF ({@code -1}) a non-blocking
     * {@code FileInputStream} emits before the terminal's reply lands. Once the
     * script is exhausted every read returns {@code exhausted}.
     */
    private static final class ScriptedReader extends NonBlockingReader {
        private final Deque<Integer> script = new ArrayDeque<>();
        private final int exhausted;

        ScriptedReader(int exhausted, int... values) {
            this.exhausted = exhausted;
            for (int v : values) {
                script.add(v);
            }
        }

        boolean isExhausted() {
            return script.isEmpty();
        }

        @Override
        protected int read(long timeout, boolean isPeek) {
            Integer next = isPeek ? script.peekFirst() : script.pollFirst();
            return next != null ? next : exhausted;
        }

        @Override
        public int readBuffered(char[] b, int off, int len, long timeout) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {}
    }

    @Test
    void readProbeCharPollsPastTransientEof() throws IOException {
        // Three spurious EOFs, then 'X'. Must not give up on the first EOF.
        ScriptedReader in = new ScriptedReader(
                NonBlockingReader.READ_EXPIRED,
                NonBlockingReader.EOF,
                NonBlockingReader.EOF,
                NonBlockingReader.EOF,
                'X');
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        assertEquals('X', AbstractTerminal.readProbeChar(in, deadline));
    }

    @Test
    void readProbeCharReturnsEofOnlyAfterDeadline() throws IOException {
        // Nothing but spurious EOFs: poll until the deadline, then report -1
        // rather than bailing on the first one.
        ScriptedReader in = new ScriptedReader(NonBlockingReader.EOF);
        long start = System.nanoTime();
        assertEquals(-1, AbstractTerminal.readProbeChar(in, start + TimeUnit.MILLISECONDS.toNanos(50)));
        assertTrue(
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) >= 40,
                "should have polled until the deadline, not returned on the first EOF");
    }

    @Test
    void probeCapturesResponseDespiteTransientEof() throws Exception {
        // The reply (DECRPM "mode 2027 set" + DA1 sentinel) is preceded by
        // spurious EOFs, as on a real ssh/native terminal where the round trip
        // loses the race against the non-blocking read.
        String reply = "\033[?2027;1$y\033[?64c";
        int[] script = new int[3 + reply.length()];
        script[0] = NonBlockingReader.EOF;
        script[1] = NonBlockingReader.EOF;
        script[2] = NonBlockingReader.EOF;
        for (int i = 0; i < reply.length(); i++) {
            script[3 + i] = reply.charAt(i);
        }

        ByteArrayOutputStream masterOutput = new ByteArrayOutputStream();
        ScriptedReader in = new ScriptedReader(NonBlockingReader.READ_EXPIRED, script);
        try (LineDisciplineTerminal terminal =
                new LineDisciplineTerminal("test", "xterm-256color", masterOutput, StandardCharsets.UTF_8) {
                    @Override
                    public NonBlockingReader reader() {
                        return in;
                    }
                }) {
            // Before the fix this returned false: the first spurious EOF aborted
            // the read, the reply was never consumed, and it leaked to the console.
            assertTrue(terminal.supportsGraphemeClusterMode());
            // The probe query was still emitted to the terminal.
            assertTrue(masterOutput.toString(StandardCharsets.UTF_8).contains("\033[?2027$p"));
            // The whole reply was consumed, so nothing is left to leak.
            assertTrue(in.isExhausted());
        }
    }

    @Test
    void appleTerminalOverSshDoesNotDisplayProbeCharacters() throws Exception {
        AppleTerminalOutput masterOutput = new AppleTerminalOutput();
        try (LineDisciplineTerminal terminal = appleTerminalOverSsh(masterOutput)) {
            assertFalse(terminal.isModeSupported(Mode.GRAPHEME_CLUSTER));

            String input = "print";
            terminal.processInputBytes(input.getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < input.length(); i++) {
                assertEquals(input.charAt(i), terminal.reader().read(100));
            }
            assertEquals(NonBlockingReader.READ_EXPIRED, terminal.reader().read(10));
            assertEquals(input, masterOutput.displayed());
        }
    }

    @Test
    void appleTerminalOverSshPreservesInputQueuedAfterDa2() throws Exception {
        AppleTerminalOutput masterOutput = new AppleTerminalOutput();
        masterOutput.inputAfterDa2 = "p";
        try (LineDisciplineTerminal terminal = appleTerminalOverSsh(masterOutput)) {
            assertTrue(terminal.supportsGraphemeClusterMode());

            assertEquals('p', terminal.reader().read(100));
            assertEquals(NonBlockingReader.READ_EXPIRED, terminal.reader().read(10));
            assertFalse(masterOutput.toString(StandardCharsets.UTF_8).contains("$p"));
        }
    }

    private static LineDisciplineTerminal appleTerminalOverSsh(AppleTerminalOutput masterOutput) throws IOException {
        LineDisciplineTerminal terminal =
                new LineDisciplineTerminal("test", "xterm-256color", masterOutput, StandardCharsets.UTF_8) {
                    private final NonBlockingReader probeReader = new TerminalProbeReader(super.reader());

                    @Override
                    public SystemStream getSystemStream() {
                        return SystemStream.Output;
                    }

                    @Override
                    public NonBlockingReader reader() {
                        return probeReader;
                    }
                };
        masterOutput.terminal = terminal;
        terminal.setEnv(name -> "SSH_TTY".equals(name) ? "/dev/pts/1" : null);
        return terminal;
    }

    @Test
    void preservesTypingWhenDa2IsUnanswered() throws Exception {
        try (SshProbeTerminal terminal = new SshProbeTerminal("print", "\033[?2027;1$y\033[?64c")) {
            assertTrue(terminal.isModeSupported(Mode.GRAPHEME_CLUSTER));
            assertEquals('p', terminal.reader().peek(100));
            char[] input = new char[5];
            assertEquals(input.length, terminal.reader().readBuffered(input, 100));
            assertEquals("print", new String(input));
            assertEquals(NonBlockingReader.READ_EXPIRED, terminal.reader().read(10));
        }
    }

    @Test
    void waitsForDa1AfterALateDa2Reply() throws Exception {
        String batchReplies = "\033[>0;400;0c\033[?2027;1$y\033[?64;4c";
        try (SshProbeTerminal terminal = new SshProbeTerminal("", batchReplies)) {
            assertTrue(terminal.isModeSupported(Mode.GRAPHEME_CLUSTER));
            assertTrue(terminal.isModeSupported(Mode.SIXEL));
            assertEquals(NonBlockingReader.READ_EXPIRED, terminal.reader().read(10));
        }
    }

    private static final class SshProbeTerminal extends LineDisciplineTerminal {
        private final NonBlockingReader probeReader = new TerminalProbeReader(super.reader());
        private final PrintWriter probeWriter;

        SshProbeTerminal(String firstReply, String batchReplies) throws IOException {
            super("test", "xterm-256color", new ByteArrayOutputStream(), StandardCharsets.UTF_8);
            setEnv(name -> "SSH_TTY".equals(name) ? "/dev/pts/1" : null);
            probeWriter = new PrintWriter(new StringWriter() {
                @Override
                public void flush() {
                    String query = toString();
                    getBuffer().setLength(0);
                    try {
                        if (query.contains("\033[>c")) {
                            inject(firstReply);
                        }
                        if (query.contains("\033[c")) {
                            inject(batchReplies);
                        }
                    } catch (IOException e) {
                        throw new AssertionError(e);
                    }
                }
            });
        }

        private void inject(String input) throws IOException {
            slaveInputPipe.write(input.getBytes(StandardCharsets.UTF_8));
            slaveInputPipe.flush();
        }

        @Override
        public SystemStream getSystemStream() {
            return SystemStream.Output;
        }

        @Override
        public NonBlockingReader reader() {
            return probeReader;
        }

        @Override
        public PrintWriter writer() {
            return probeWriter;
        }
    }

    @Test
    void timedOutCprDoesNotLeakIntoNextEmojiMeasurement() throws Exception {
        try (PartialCprTerminal terminal = new PartialCprTerminal()) {
            // The flag CPR times out mid-reply, leaving "ESC[1;" in the probe
            // reader. Before the fix the ZWJ measurement completed it with the
            // next "3R", producing a bogus 2-column displacement and falsely
            // reporting ZWJ grouping.
            assertFalse(terminal.supportsGraphemeClusterMode());
        }
    }

    private static final class PartialCprTerminal extends LineDisciplineTerminal {
        private final NonBlockingReader probeReader = new TerminalProbeReader(super.reader());
        private final PrintWriter probeWriter;
        private int dsrQueries;

        PartialCprTerminal() throws IOException {
            super("test", "xterm-256color", new ByteArrayOutputStream(), StandardCharsets.UTF_8);
            setEnv(name -> "SSH_TTY".equals(name) ? "/dev/pts/1" : null);
            probeWriter = new PrintWriter(new StringWriter() {
                @Override
                public void flush() {
                    String query = toString();
                    getBuffer().setLength(0);
                    try {
                        if (query.contains("\033[>c")) {
                            inject("\033[>0;400;0c");
                        }
                        if (query.contains("\033[c")) {
                            inject("\033[?1;2c");
                        }
                        int count = 0;
                        int index = query.indexOf("\033[6n");
                        while (index >= 0) {
                            count++;
                            index = query.indexOf("\033[6n", index + 1);
                        }
                        for (int i = 0; i < count; i++) {
                            dsrQueries++;
                            if (dsrQueries == 1) {
                                inject("\033[1;1R");
                            } else if (dsrQueries == 2) {
                                inject("\033[1;");
                            } else {
                                inject("3R");
                            }
                        }
                    } catch (IOException e) {
                        throw new AssertionError(e);
                    }
                }
            });
        }

        private void inject(String input) throws IOException {
            slaveInputPipe.write(input.getBytes(StandardCharsets.UTF_8));
            slaveInputPipe.flush();
        }

        @Override
        public SystemStream getSystemStream() {
            return SystemStream.Output;
        }

        @Override
        public NonBlockingReader reader() {
            return probeReader;
        }

        @Override
        public PrintWriter writer() {
            return probeWriter;
        }
    }

    @Test
    void da1ClassificationAcceptsBothPrivateAndStandardReplies() {
        assertTrue(TerminalProbeReader.isDa1("\033[?1;2c"));
        assertTrue(TerminalProbeReader.isDa1("\033[64;4c"));
        assertFalse(TerminalProbeReader.isDa1("\033[>1;95;0c"));
        assertFalse(TerminalProbeReader.isDa1("\033[?2027;1$y"));
        assertFalse(TerminalProbeReader.isDa1(null));
    }

    private static final class AppleTerminalOutput extends ByteArrayOutputStream {
        private LineDisciplineTerminal terminal;
        private String inputAfterDa2 = "";
        private int repliedThrough;
        private int cursorQueries;

        @Override
        public void flush() throws IOException {
            String output = toString(StandardCharsets.UTF_8);
            String pending = output.substring(repliedThrough);
            repliedThrough = output.length();
            if (pending.contains("\033[>c")) {
                reply("\033[>1;95;0c" + inputAfterDa2);
            }
            if (pending.contains("\033[c")) {
                reply("\033[?1;2c");
            }
            if (pending.contains("\033[6n")) {
                reply(cursorQueries++ == 0 ? "\033[1;1R" : "\033[1;3R");
            }
        }

        private void reply(String response) throws IOException {
            terminal.slaveInputPipe.write(response.getBytes(StandardCharsets.UTF_8));
            terminal.slaveInputPipe.flush();
        }

        String displayed() {
            // Terminal.app consumes the supported sequences and renders the final byte of DECRQM.
            return toString(StandardCharsets.UTF_8)
                    .replace("\033[>c", "")
                    .replace("\033[c", "")
                    .replace("\033[?u", "")
                    .replaceAll("\033\\[\\?\\d+\\$p", "p");
        }
    }
}
