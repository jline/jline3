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
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import org.jline.terminal.Attributes;
import org.jline.terminal.Size;
import org.jline.terminal.Sized;
import org.jline.terminal.Terminal.SignalHandler;
import org.jline.terminal.spi.Pty;
import org.jline.terminal.spi.SystemStream;
import org.jline.terminal.spi.TerminalProvider;
import org.jline.utils.NonBlocking;
import org.jline.utils.NonBlockingPumpReader;
import org.jline.utils.PumpReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PosixPtyTerminalPumpTest {

    @Test
    @Timeout(10)
    void inputPumpBatchesFlushForAvailableBytes() throws Exception {
        BlockingInputStream in = new BlockingInputStream();
        CapturingOutputStream masterOutput = new CapturingOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput),
                in,
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            in.write(new byte[] {'A', 'B', 'C'});
            assertEquals("ABC", masterOutput.awaitBytes(3));
            assertEquals(List.of(1, 1, 1), masterOutput.writeLengths());
            assertEquals(List.of(3), masterOutput.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void inputPumpFallsBackWhenAvailableFails() throws Exception {
        TestInputStream in = TestInputStream.failingAvailable();
        CapturingOutputStream masterOutput = new CapturingOutputStream();
        TestPty pty = new TestPty(masterOutput);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                pty,
                in,
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            in.write('A');
            assertEquals("A", masterOutput.awaitBytes(1));
            in.write('B');
            assertEquals("AB", masterOutput.awaitBytes(2));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void inputPumpDoesNotUseBulkRead() throws Exception {
        TestInputStream in = TestInputStream.failingBulkRead();
        CapturingOutputStream masterOutput = new CapturingOutputStream();
        TestPty pty = new TestPty(masterOutput);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                pty,
                in,
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            in.write(new byte[] {'A', 'B'});
            assertEquals("AB", masterOutput.awaitBytes(2));
            assertEquals(List.of(2), masterOutput.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void inputPumpIgnoresUncheckedBulkReadFailure() throws Exception {
        TestInputStream in = TestInputStream.failingUncheckedBulkRead();
        CapturingOutputStream masterOutput = new CapturingOutputStream();
        TestPty pty = new TestPty(masterOutput);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                pty,
                in,
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            in.write(new byte[] {'A', 'B'});
            assertEquals("AB", masterOutput.awaitBytes(2));
            assertEquals(List.of(2), masterOutput.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void inputPumpRechecksAvailabilityAndStopsAtPause() throws Exception {
        InputStream in = new ChangingAvailabilityInputStream();
        AtomicReference<PosixPtyTerminal> terminalReference = new AtomicReference<>();
        CapturingOutputStream masterOutput = new CapturingOutputStream() {
            @Override
            public synchronized void write(int b) {
                super.write(b);
                terminalReference.get().pause();
            }
        };
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput, new InterruptingInputStream()),
                in,
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        terminalReference.set(terminal);
        try {
            terminal.resume();

            assertEquals("A", masterOutput.awaitBytes(1));
            assertEquals(List.of(1), masterOutput.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void inputPumpFlushesTransferredBytesWhenReadFails() throws Exception {
        CapturingOutputStream masterOutput = new CapturingOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput),
                new FailingReadInputStream(),
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            assertEquals("AB", masterOutput.awaitBytes(2));
            assertEquals(List.of(2), masterOutput.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void inputPumpDoesNotRestartAfterInterruptedDestinationWrite() throws Exception {
        BlockingInputStream in = new BlockingInputStream();
        BlockingUntilClosedInputStream masterInput = new BlockingUntilClosedInputStream();
        AtomicReference<PosixPtyTerminal> terminalReference = new AtomicReference<>();
        InterruptingWriteOutputStream masterOutput = new InterruptingWriteOutputStream(() -> {
            terminalReference.get().pause();
            terminalReference.get().resume();
        });
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput, masterInput),
                in,
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        terminalReference.set(terminal);
        try {
            terminal.resume();
            Thread originalInputPump = findPumpThread(terminal, " input pump thread");
            in.write(new byte[] {'A', 'B'});

            masterOutput.awaitFailure();
            originalInputPump.join(5000);
            assertFalse(originalInputPump.isAlive());
            assertEquals(1, in.available());
        } finally {
            masterInput.close();
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void inputPumpDoesNotRestartWhenInterruptedReadRecoveryFlushFails() throws Exception {
        AtomicReference<PosixPtyTerminal> terminalReference = new AtomicReference<>();
        InterruptOnSecondReadInputStream in = new InterruptOnSecondReadInputStream(
                () -> terminalReference.get().pause());
        FailingFlushOutputStream masterOutput = new FailingFlushOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput, new BlockingUntilClosedInputStream()),
                in,
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        terminalReference.set(terminal);
        try {
            Thread resumer = new Thread(terminal::resume);
            in.resumeAfterInterrupt(resumer);
            terminal.resume();
            Thread originalInputPump = findPumpThread(terminal, " input pump thread");

            originalInputPump.join(5000);
            assertFalse(originalInputPump.isAlive());
            resumer.join(5000);
            assertFalse(resumer.isAlive());
            assertEquals(2, in.reads());
        } finally {
            terminal.close();
        }
    }

    private static Thread findPumpThread(PosixPtyTerminal terminal, String suffix) {
        String name = terminal + suffix;
        Thread thread = Thread.getAllStackTraces().keySet().stream()
                .filter(candidate -> candidate.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Pump thread not found: " + name));
        return thread;
    }

    @Test
    @Timeout(10)
    void inputPumpFlushesBeforeReadingIncompleteCharacter() throws Exception {
        PumpReader reader = new PumpReader();
        CapturingOutputStream masterOutput = new CapturingOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput),
                reader.createInputStream(StandardCharsets.UTF_8),
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();
            reader.getWriter().write("A\uD83D");

            assertEquals("A", masterOutput.awaitBytes(1));
            assertEquals(List.of(1), masterOutput.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void inputPumpFlushesBeforeNonBlockingStreamReadsIncompleteCharacter() throws Exception {
        NonBlockingPumpReader reader = new NonBlockingPumpReader();
        CapturingOutputStream masterOutput = new CapturingOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput),
                NonBlocking.nonBlockingStream(reader, StandardCharsets.UTF_8),
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();
            reader.getWriter().write("A\uD83D");

            assertEquals("A", masterOutput.awaitBytes(1));
            assertEquals(List.of(1), masterOutput.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void resumeReplacesPumpAfterPauseFlushCompletes() throws Exception {
        BlockingInputStream in = new BlockingInputStream();
        BlockingUntilClosedInputStream masterInput = new BlockingUntilClosedInputStream();
        AtomicReference<PosixPtyTerminal> terminalReference = new AtomicReference<>();
        BlockingFlushOutputStream masterOutput =
                new BlockingFlushOutputStream(() -> terminalReference.get().pause(), true);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput, masterInput),
                in,
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        terminalReference.set(terminal);
        try {
            terminal.resume();
            in.write(new byte[] {'A', 'B'});
            masterOutput.awaitFlush();

            assertFalse(masterOutput.isFlushComplete());
            terminal.resume();
            masterOutput.releaseFlush();
            assertEquals("AB", masterOutput.awaitBytes(2));
            terminal.pause();
            masterInput.close();
            terminal.pause(true);
        } finally {
            masterOutput.releaseFlush();
            masterInput.close();
            in.close();
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void waitingPauseJoinsRetiringFlush() throws Exception {
        BlockingInputStream in = new BlockingInputStream();
        BlockingFlushOutputStream masterOutput = new BlockingFlushOutputStream(null, false);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput, new InterruptingInputStream()),
                in,
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();
            in.write(new byte[] {'A', 'B'});
            masterOutput.awaitFlush();

            assertFalse(masterOutput.isFlushComplete());
            terminal.pause();
            terminal.resume();
            Thread waitingPause = new Thread(() -> {
                try {
                    terminal.pause(true);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            waitingPause.start();
            waitingPause.join(100);
            assertTrue(waitingPause.isAlive());

            masterOutput.releaseFlush();
            waitingPause.join(5000);
            assertFalse(waitingPause.isAlive());
        } finally {
            masterOutput.releaseFlush();
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void inputPumpCapsContinuouslyAvailableBatch() throws Exception {
        CapturingOutputStream masterOutput = new CapturingOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(masterOutput),
                new ContinuouslyAvailableInputStream(8193),
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            assertEquals(List.of(8192), masterOutput.awaitFlushSizes(1).subList(0, 1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpFallsBackWhenAvailableFails() throws Exception {
        TestInputStream masterInput = TestInputStream.failingAvailable();
        CapturingOutputStream out = new CapturingOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(new ByteArrayOutputStream(), masterInput),
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            masterInput.write(new byte[] {'A', 'B'});
            assertEquals("AB", out.awaitBytes(2));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpDoesNotUseBulkRead() throws Exception {
        TestInputStream masterInput = TestInputStream.failingBulkRead();
        CapturingOutputStream out = new CapturingOutputStream();
        TestPty pty = new TestPty(new ByteArrayOutputStream(), masterInput);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                pty,
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            masterInput.write(new byte[] {'A', 'B'});
            assertEquals("AB", out.awaitBytes(2));
            assertEquals(List.of(2), out.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpIgnoresUncheckedBulkReadFailure() throws Exception {
        TestInputStream masterInput = TestInputStream.failingUncheckedBulkRead();
        CapturingOutputStream out = new CapturingOutputStream();
        TestPty pty = new TestPty(new ByteArrayOutputStream(), masterInput);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                pty,
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            masterInput.write(new byte[] {'A', 'B'});
            assertEquals("AB", out.awaitBytes(2));
            assertEquals(List.of(2), out.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpRechecksAvailabilityBeforeAdditionalReads() throws Exception {
        CapturingOutputStream out = new CapturingOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(new ByteArrayOutputStream(), new ChangingAvailabilityInputStream()),
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            assertEquals("AB", out.awaitBytes(2));
            assertEquals(List.of(2), out.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpFlushesTransferredBytesWhenReadFailsAndCloses() throws Exception {
        TestPty pty = new TestPty(new ByteArrayOutputStream(), new FailingReadInputStream());
        CapturingOutputStream out = new CapturingOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                pty,
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            assertEquals("AB", out.awaitBytes(2));
            assertEquals(List.of(2), out.awaitFlushSizes(1));
            assertTrue(pty.awaitClosed());
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpCapsContinuouslyAvailableBatch() throws Exception {
        CapturingOutputStream out = new CapturingOutputStream();
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(new ByteArrayOutputStream(), new ContinuouslyAvailableInputStream(8193)),
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();

            assertEquals(List.of(8192), out.awaitFlushSizes(1).subList(0, 1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpFlushesPrefixWhenDestinationWriteFails() throws Exception {
        FailingSecondWriteOutputStream out = new FailingSecondWriteOutputStream();
        TestInputStream masterInput = new TestInputStream(false, false);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                new TestPty(new ByteArrayOutputStream(), masterInput),
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();
            masterInput.write(new byte[] {'A', 'B'});

            assertEquals(List.of(1), out.awaitFlushSizes(1));
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpDoesNotRetryFailedBatchFlush() throws Exception {
        FailFirstFlushOutputStream out = new FailFirstFlushOutputStream();
        TestInputStream masterInput = new TestInputStream(false, false);
        TestPty pty = new TestPty(new ByteArrayOutputStream(), masterInput);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                pty,
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();
            masterInput.write(new byte[] {'A', 'B'});

            assertEquals("AB", out.awaitBytes(2));
            assertTrue(pty.awaitClosed());
            assertEquals(1, out.flushAttempts());
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpDoesNotFlushAfterFirstWriteFails() throws Exception {
        FailingWriteOutputStream out = new FailingWriteOutputStream();
        TestInputStream masterInput = new TestInputStream(false, false);
        TestPty pty = new TestPty(new ByteArrayOutputStream(), masterInput);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                pty,
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();
            masterInput.write('A');

            assertTrue(pty.awaitClosed());
            assertEquals(0, out.flushCalls());
        } finally {
            terminal.close();
        }
    }

    @Test
    @Timeout(10)
    void outputPumpDoesNotClosePtyAfterUncheckedOutputFailure() throws Exception {
        TestInputStream masterInput = new TestInputStream(false, false);
        FailOnceOutputStream out = new FailOnceOutputStream();
        TestPty pty = new TestPty(new ByteArrayOutputStream(), masterInput);
        PosixPtyTerminal terminal = new PosixPtyTerminal(
                "test",
                "dumb",
                pty,
                new BlockingInputStream(),
                out,
                StandardCharsets.UTF_8,
                SignalHandler.SIG_DFL,
                true);
        try {
            terminal.resume();
            masterInput.write('A');
            out.awaitFailure();
            terminal.pause(true);

            assertFalse(pty.isClosed());

            terminal.resume();
            masterInput.write('B');
            assertEquals("B", out.awaitBytes(1));
        } finally {
            terminal.close();
        }
    }

    private static class TestPty implements Pty {
        private final InputStream masterInput;
        private final OutputStream masterOutput;
        private final PipedInputStream slaveInput = new PipedInputStream();
        private final PipedOutputStream slaveInputWriter;
        private boolean closed;

        TestPty(OutputStream masterOutput) throws IOException {
            this(masterOutput, new BlockingInputStream());
        }

        TestPty(OutputStream masterOutput, InputStream masterInput) throws IOException {
            this.masterOutput = masterOutput;
            this.masterInput = masterInput;
            this.slaveInputWriter = new PipedOutputStream(slaveInput);
        }

        @Override
        public InputStream getMasterInput() {
            return masterInput;
        }

        @Override
        public OutputStream getMasterOutput() {
            return masterOutput;
        }

        @Override
        public InputStream getSlaveInput() {
            return slaveInput;
        }

        @Override
        public OutputStream getSlaveOutput() {
            return new ByteArrayOutputStream();
        }

        @Override
        public Attributes getAttr() {
            return new Attributes();
        }

        @Override
        public void setAttr(Attributes attr) {}

        @Override
        public Size getSize() {
            return Size.of(80, 24);
        }

        @Override
        public void setSize(Sized size) {}

        @Override
        public SystemStream getSystemStream() {
            return null;
        }

        @Override
        public TerminalProvider getProvider() {
            return null;
        }

        @Override
        public synchronized void close() throws IOException {
            slaveInputWriter.close();
            slaveInput.close();
            masterInput.close();
            masterOutput.close();
            closed = true;
            notifyAll();
        }

        synchronized boolean awaitClosed() throws InterruptedException {
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (!closed) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    break;
                }
                wait(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
            }
            return closed;
        }

        synchronized boolean isClosed() {
            return closed;
        }
    }

    private static class TestInputStream extends BlockingInputStream {
        private final boolean failAvailable;
        private final boolean failBulkReadUnchecked;

        static TestInputStream failingAvailable() {
            return new TestInputStream(true, false);
        }

        static TestInputStream failingBulkRead() {
            return new TestInputStream(false, false);
        }

        static TestInputStream failingUncheckedBulkRead() {
            return new TestInputStream(false, true);
        }

        private TestInputStream(boolean failAvailable, boolean failBulkReadUnchecked) {
            this.failAvailable = failAvailable;
            this.failBulkReadUnchecked = failBulkReadUnchecked;
        }

        @Override
        public synchronized int available() throws IOException {
            if (failAvailable) {
                throw new IOException("available is unsupported");
            }
            return super.available();
        }

        @Override
        public synchronized int read(byte[] buffer, int offset, int length) throws IOException {
            if (!failAvailable) {
                if (failBulkReadUnchecked) {
                    throw new UnsupportedOperationException("bulk reads are unsupported");
                }
                throw new IOException("bulk reads are unsupported");
            }
            return super.read(buffer, offset, length);
        }
    }

    private static class BlockingInputStream extends InputStream {
        private final Queue<Integer> bytes = new ArrayDeque<>();
        private boolean closed;

        synchronized void write(int b) {
            bytes.add(b);
            notifyAll();
        }

        synchronized void write(byte[] data) {
            for (byte b : data) {
                bytes.add(b & 0xff);
            }
            notifyAll();
        }

        @Override
        public synchronized int read() throws IOException {
            while (bytes.isEmpty() && !closed) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return -1;
                }
            }
            if (bytes.isEmpty()) {
                return -1;
            }
            return bytes.remove();
        }

        @Override
        public synchronized int available() throws IOException {
            return bytes.size();
        }

        @Override
        public synchronized void close() {
            closed = true;
            notifyAll();
        }
    }

    private static class ChangingAvailabilityInputStream extends InputStream {
        private int readCount;
        private int availableCount;

        @Override
        public int read() throws IOException {
            switch (readCount++) {
                case 0:
                    return 'A';
                case 1:
                    return 'B';
                default:
                    throw new IOException("read past reported availability");
            }
        }

        @Override
        public int available() {
            return availableCount++ == 0 ? 2 : 0;
        }
    }

    private static class FailingReadInputStream extends InputStream {
        private int readCount;

        @Override
        public int read() throws IOException {
            switch (readCount++) {
                case 0:
                    return 'A';
                case 1:
                    return 'B';
                default:
                    throw new IOException("read failed");
            }
        }

        @Override
        public int available() {
            return 1;
        }
    }

    private static class ContinuouslyAvailableInputStream extends InputStream {
        private final int byteCount;
        private int position;

        private ContinuouslyAvailableInputStream(int byteCount) {
            this.byteCount = byteCount;
        }

        @Override
        public int read() {
            return position < byteCount ? position++ & 0xff : -1;
        }

        @Override
        public int available() {
            return byteCount - position;
        }
    }

    private static class InterruptingInputStream extends InputStream {
        private boolean closed;

        @Override
        public synchronized int read() throws IOException {
            while (!closed) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                }
            }
            return -1;
        }

        @Override
        public synchronized void close() {
            closed = true;
            notifyAll();
        }
    }

    private static class BlockingUntilClosedInputStream extends InputStream {
        private boolean closed;

        @Override
        public synchronized int read() {
            while (!closed) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    // Keep blocking until closed.
                }
            }
            return -1;
        }

        @Override
        public synchronized void close() {
            closed = true;
            notifyAll();
        }
    }

    private static class CapturingOutputStream extends OutputStream {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final List<Integer> writeLengths = new ArrayList<>();
        private final List<Integer> flushSizes = new ArrayList<>();

        @Override
        public synchronized void write(int b) {
            bytes.write(b);
            writeLengths.add(1);
            notifyAll();
        }

        @Override
        public synchronized void write(byte[] buffer, int offset, int length) {
            bytes.write(buffer, offset, length);
            writeLengths.add(length);
            notifyAll();
        }

        @Override
        public synchronized void flush() throws IOException {
            flushSizes.add(bytes.size());
            notifyAll();
        }

        synchronized String awaitBytes(int count) throws InterruptedException {
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (bytes.size() < count) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    break;
                }
                wait(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
            }
            return new String(bytes.toByteArray(), StandardCharsets.US_ASCII);
        }

        synchronized String content() {
            return new String(bytes.toByteArray(), StandardCharsets.US_ASCII);
        }

        synchronized List<Integer> writeLengths() {
            return List.copyOf(writeLengths);
        }

        synchronized List<Integer> awaitFlushSizes(int count) throws InterruptedException {
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (flushSizes.size() < count) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    break;
                }
                wait(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
            }
            return List.copyOf(flushSizes);
        }
    }

    private static class FailOnceOutputStream extends CapturingOutputStream {
        private final CountDownLatch failure = new CountDownLatch(1);
        private boolean failed;

        @Override
        public synchronized void write(int b) {
            if (!failed) {
                failed = true;
                failure.countDown();
                throw new IllegalStateException("write failed");
            }
            super.write(b);
        }

        void awaitFailure() throws InterruptedException {
            failure.await();
        }
    }

    private static class FailingSecondWriteOutputStream extends CapturingOutputStream {
        private int writes;

        @Override
        public synchronized void write(int b) {
            if (++writes == 2) {
                throw new IllegalStateException("write failed");
            }
            super.write(b);
        }
    }

    private static class FailFirstFlushOutputStream extends CapturingOutputStream {
        private int flushAttempts;
        private boolean fail = true;

        @Override
        public synchronized void flush() throws IOException {
            flushAttempts++;
            if (fail) {
                fail = false;
                throw new IOException("flush failed");
            }
            super.flush();
        }

        private synchronized int flushAttempts() {
            return flushAttempts;
        }
    }

    private static class InterruptingWriteOutputStream extends OutputStream {
        private final CountDownLatch failure = new CountDownLatch(1);
        private final Runnable onFirstWrite;
        private boolean failed;

        private InterruptingWriteOutputStream(Runnable onFirstWrite) {
            this.onFirstWrite = onFirstWrite;
        }

        @Override
        public synchronized void write(int b) throws IOException {
            if (!failed) {
                failed = true;
                onFirstWrite.run();
                failure.countDown();
                throw new InterruptedIOException("write interrupted");
            }
        }

        private void awaitFailure() throws InterruptedException {
            failure.await();
        }
    }

    private static class InterruptOnSecondReadInputStream extends InputStream {
        private final Runnable onSecondRead;
        private Thread resumer;
        private int reads;

        private InterruptOnSecondReadInputStream(Runnable onSecondRead) {
            this.onSecondRead = onSecondRead;
        }

        @Override
        public synchronized int read() throws IOException {
            reads++;
            if (reads == 1) {
                return 'A';
            }
            if (reads == 2) {
                onSecondRead.run();
                if (resumer != null) {
                    resumer.start();
                }
                throw new InterruptedIOException("read interrupted");
            }
            return 'B';
        }

        @Override
        public synchronized int available() {
            return reads < 2 ? 1 : 0;
        }

        private synchronized int reads() {
            return reads;
        }

        private synchronized void resumeAfterInterrupt(Thread resumer) {
            this.resumer = resumer;
        }
    }

    private static class FailingFlushOutputStream extends CapturingOutputStream {
        @Override
        public synchronized void flush() throws IOException {
            throw new IOException("flush failed");
        }
    }

    private static class FailingWriteOutputStream extends OutputStream {
        private int flushCalls;

        @Override
        public synchronized void write(int b) throws IOException {
            throw new IOException("write failed");
        }

        @Override
        public synchronized void flush() throws IOException {
            flushCalls++;
        }

        private synchronized int flushCalls() {
            return flushCalls;
        }
    }

    private static class BlockingFlushOutputStream extends CapturingOutputStream {
        private final CountDownLatch flushing = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final CountDownLatch complete = new CountDownLatch(1);
        private final Runnable onFirstWrite;
        private final boolean invokeOnFirstWrite;
        private boolean firstWrite = true;

        private BlockingFlushOutputStream(Runnable onFirstWrite, boolean invokeOnFirstWrite) {
            this.onFirstWrite = onFirstWrite;
            this.invokeOnFirstWrite = invokeOnFirstWrite;
        }

        @Override
        public synchronized void write(int b) {
            super.write(b);
            if (firstWrite && invokeOnFirstWrite) {
                firstWrite = false;
                onFirstWrite.run();
            }
        }

        @Override
        public void flush() throws IOException {
            flushing.countDown();
            boolean interrupted = false;
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
            super.flush();
            complete.countDown();
        }

        private void awaitFlush() throws InterruptedException {
            flushing.await();
        }

        private void releaseFlush() {
            release.countDown();
        }

        private boolean isFlushComplete() {
            return complete.getCount() == 0;
        }
    }
}
