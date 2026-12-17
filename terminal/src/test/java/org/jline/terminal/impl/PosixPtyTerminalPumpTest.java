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
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import org.jline.terminal.Attributes;
import org.jline.terminal.Size;
import org.jline.terminal.Sized;
import org.jline.terminal.Terminal.SignalHandler;
import org.jline.terminal.spi.Pty;
import org.jline.terminal.spi.SystemStream;
import org.jline.terminal.spi.TerminalProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
        public synchronized void flush() {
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
}
