/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.Charset;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import org.jline.terminal.spi.Pty;
import org.jline.utils.Log;
import org.jline.utils.NonBlocking;
import org.jline.utils.NonBlockingInputStream;
import org.jline.utils.NonBlockingReader;

/**
 * Terminal implementation for POSIX systems using a pseudoterminal (PTY).
 *
 * <p>
 * The PosixPtyTerminal class provides a terminal implementation for POSIX systems
 * (Linux, macOS, etc.) that uses a pseudoterminal (PTY) for terminal operations.
 * It extends the AbstractPosixTerminal class and adds functionality specific to
 * PTY-based terminals.
 * </p>
 *
 * <p>
 * This implementation is used when a full terminal emulation is needed, such as
 * when creating a terminal for an external process or when connecting to a remote
 * terminal. It provides access to the master and slave sides of the PTY, allowing
 * for bidirectional communication with the terminal.
 * </p>
 *
 * <p>
 * Key features of this implementation include:
 * </p>
 * <ul>
 *   <li>Full terminal emulation using a pseudoterminal</li>
 *   <li>Support for terminal attributes and size changes</li>
 *   <li>Access to both master and slave sides of the PTY</li>
 *   <li>Support for non-blocking I/O</li>
 * </ul>
 *
 * @see org.jline.terminal.impl.AbstractPosixTerminal
 * @see org.jline.terminal.spi.Pty
 */
public class PosixPtyTerminal extends AbstractPosixTerminal {

    private static final int NO_BATCH_FLUSH = -1;
    private static final int MAX_BATCH_SIZE = 8192;

    private final InputStream in;
    private final OutputStream out;
    private final InputStream masterInput;
    private final OutputStream masterOutput;
    private final NonBlockingInputStream input;
    private final OutputStream output;
    private final NonBlockingReader reader;
    private final PrintWriter writer;

    private final Object lock = new Object();
    private Thread inputPumpThread;
    private Thread outputPumpThread;
    private final Set<Thread> inputPumpThreads = new HashSet<>();
    private final Set<Thread> outputPumpThreads = new HashSet<>();
    private boolean restartInputPump;
    private boolean restartOutputPump;
    private boolean paused = true;
    private final boolean pollAvailable;

    public PosixPtyTerminal(String name, String type, Pty pty, InputStream in, OutputStream out, Charset encoding)
            throws IOException {
        this(name, type, pty, in, out, encoding, SignalHandler.SIG_DFL);
    }

    public PosixPtyTerminal(
            String name,
            String type,
            Pty pty,
            InputStream in,
            OutputStream out,
            Charset encoding,
            SignalHandler signalHandler)
            throws IOException {
        this(name, type, pty, in, out, encoding, signalHandler, false);
    }

    @SuppressWarnings("this-escape")
    public PosixPtyTerminal(
            String name,
            String type,
            Pty pty,
            InputStream in,
            OutputStream out,
            Charset encoding,
            SignalHandler signalHandler,
            boolean paused)
            throws IOException {
        this(name, type, pty, in, out, encoding, encoding, encoding, signalHandler, paused);
    }

    @SuppressWarnings("this-escape")
    public PosixPtyTerminal(
            String name,
            String type,
            Pty pty,
            InputStream in,
            OutputStream out,
            Charset encoding,
            Charset inputEncoding,
            Charset outputEncoding,
            SignalHandler signalHandler,
            boolean paused)
            throws IOException {
        super(name, type, pty, encoding, inputEncoding, outputEncoding, signalHandler);
        this.in = Objects.requireNonNull(in);
        this.out = Objects.requireNonNull(out);
        this.masterInput = pty.getMasterInput();
        this.masterOutput = pty.getMasterOutput();
        this.input = NonBlocking.nonBlocking(name, pty.getSlaveInput());
        this.output = pty.getSlaveOutput();
        this.reader = NonBlocking.nonBlocking(name, input, inputEncoding());
        this.writer = new PrintWriter(new OutputStreamWriter(output, outputEncoding()));
        this.pollAvailable = pty instanceof AbstractPty && ((AbstractPty) pty).hasSlavePollSupport();
        parseInfoCmp();
        if (!paused) {
            resume();
        }
    }

    public InputStream input() {
        checkClosed();
        return input;
    }

    public NonBlockingReader reader() {
        checkClosed();
        return reader;
    }

    public OutputStream output() {
        checkClosed();
        return output;
    }

    public PrintWriter writer() {
        checkClosed();
        return writer;
    }

    @Override
    protected boolean hasPollSupport() {
        return pollAvailable;
    }

    @Override
    protected void doClose() throws IOException {
        synchronized (lock) {
            paused = true;
            restartInputPump = false;
            restartOutputPump = false;
        }
        // Close the slave output to signal EOF on the master side, which
        // reliably unblocks pumpOut's masterInput.read() on all platforms
        // (including macOS where closing the master fd from another thread
        // may not unblock a blocked read on the same fd).
        try {
            output.close();
        } catch (IOException e) {
            // ignore
        }
        try {
            masterInput.close();
        } catch (IOException e) {
            // ignore
        }
        super.doClose();
        reader.close();
    }

    @Override
    public boolean canPauseResume() {
        return true;
    }

    @Override
    public void pause() {
        try {
            pause(false);
        } catch (InterruptedException e) {
            // nah
        }
    }

    @Override
    public void pause(boolean wait) throws InterruptedException {
        Set<Thread> pumps;
        synchronized (lock) {
            paused = true;
            pumps = new HashSet<>(inputPumpThreads);
            pumps.addAll(outputPumpThreads);
        }
        for (Thread pump : pumps) {
            pump.interrupt();
        }
        if (wait) {
            for (Thread pump : pumps) {
                pump.join();
            }
        }
    }

    @Override
    public void resume() {
        synchronized (lock) {
            boolean wasPaused = paused;
            paused = false;
            if (inputPumpThread == null) {
                startInputPump();
            } else if (wasPaused) {
                restartInputPump = true;
            }
            if (outputPumpThread == null) {
                startOutputPump();
            } else if (wasPaused) {
                restartOutputPump = true;
            }
        }
    }

    private void startInputPump() {
        inputPumpThread = new Thread(this::pumpIn, toString() + " input pump thread");
        inputPumpThreads.add(inputPumpThread);
        restartInputPump = false;
        inputPumpThread.setDaemon(true);
        inputPumpThread.start();
    }

    private void startOutputPump() {
        outputPumpThread = new Thread(this::pumpOut, toString() + " output pump thread");
        outputPumpThreads.add(outputPumpThread);
        restartOutputPump = false;
        outputPumpThread.setDaemon(true);
        outputPumpThread.start();
    }

    @Override
    public boolean paused() {
        synchronized (lock) {
            return paused;
        }
    }

    private void pumpIn() {
        boolean batchFlushes = true;
        boolean pausedExit = false;
        try {
            for (; ; ) {
                synchronized (lock) {
                    if (paused) {
                        pausedExit = true;
                        return;
                    }
                }
                int b;
                try {
                    b = in.read();
                } catch (InterruptedIOException e) {
                    pausedExit = true;
                    throw e;
                }
                if (b < 0) {
                    input.close();
                    break;
                }
                writeAfterRead(masterOutput, b, 0);
                if (batchFlushes) {
                    int available = 0;
                    int batchSize = 1;
                    while (batchSize < MAX_BATCH_SIZE && (available = available(in)) > 0) {
                        boolean pause;
                        synchronized (lock) {
                            pause = paused;
                        }
                        if (pause) {
                            flush(masterOutput);
                            pausedExit = true;
                            return;
                        }
                        try {
                            b = in.read();
                        } catch (InterruptedIOException e) {
                            try {
                                flush(masterOutput);
                            } catch (IOException | RuntimeException flushException) {
                                if (flushException != e) {
                                    e.addSuppressed(flushException);
                                }
                                throw e;
                            }
                            pausedExit = true;
                            throw e;
                        } catch (IOException | RuntimeException e) {
                            try {
                                flush(masterOutput);
                            } catch (IOException | RuntimeException flushException) {
                                if (flushException != e) {
                                    e.addSuppressed(flushException);
                                }
                            }
                            throw e;
                        }
                        if (b < 0) {
                            flush(masterOutput);
                            input.close();
                            return;
                        }
                        writeAfterRead(masterOutput, b, batchSize);
                        batchSize++;
                    }
                    if (batchSize < MAX_BATCH_SIZE && available == NO_BATCH_FLUSH) {
                        Log.debug(
                                "Input stream does not support availability checks; continuing with immediate flushes");
                        batchFlushes = false;
                    }
                }
                flush(masterOutput);
            }
        } catch (InterruptedIOException e) {
            if (!closed) {
                Log.warn("Error in input pump", e);
            }
        } catch (IOException e) {
            if (!closed) {
                Log.warn("Error in input pump", e);
            }
        } catch (RuntimeException e) {
            if (!closed) {
                Log.warn("Error in input pump", e);
            }
            return;
        } finally {
            synchronized (lock) {
                inputPumpThreads.remove(Thread.currentThread());
                if (inputPumpThread == Thread.currentThread()) {
                    inputPumpThread = null;
                    if (!paused && pausedExit && restartInputPump) {
                        startInputPump();
                    } else {
                        restartInputPump = false;
                    }
                }
            }
        }
    }

    private void pumpOut() {
        boolean batchFlushes = true;
        boolean closeTerminal = false;
        boolean pausedExit = false;
        try {
            pump:
            for (; ; ) {
                synchronized (lock) {
                    if (paused) {
                        pausedExit = true;
                        return;
                    }
                }
                int b = masterInput.read();
                if (b < 0) {
                    input.close();
                    closeTerminal = true;
                    break;
                }
                writeAfterRead(out, b, 0);
                if (batchFlushes) {
                    int available = 0;
                    int batchSize = 1;
                    while (batchSize < MAX_BATCH_SIZE && (available = available(masterInput)) > 0) {
                        boolean pause;
                        synchronized (lock) {
                            pause = paused;
                        }
                        if (pause) {
                            pausedExit = true;
                            flush(out);
                            return;
                        }
                        b = readAfterWrite(masterInput, out);
                        if (b < 0) {
                            flush(out);
                            input.close();
                            closeTerminal = true;
                            break pump;
                        }
                        writeAfterRead(out, b, batchSize);
                        batchSize++;
                    }
                    if (batchSize < MAX_BATCH_SIZE && available == NO_BATCH_FLUSH) {
                        Log.debug(
                                "Master stream does not support availability checks; continuing with immediate flushes");
                        batchFlushes = false;
                    }
                }
                flush(out);
            }
        } catch (IOException e) {
            if (!closed) {
                Log.warn("Error in output pump", e);
            }
            synchronized (lock) {
                closeTerminal = outputPumpThread == Thread.currentThread();
            }
        } catch (RuntimeException e) {
            if (!closed) {
                Log.warn("Error in output pump", e);
            }
            return;
        } finally {
            synchronized (lock) {
                outputPumpThreads.remove(Thread.currentThread());
                if (outputPumpThread == Thread.currentThread()) {
                    outputPumpThread = null;
                    if (!paused && pausedExit && restartOutputPump && !closeTerminal) {
                        startOutputPump();
                    } else {
                        restartOutputPump = false;
                    }
                }
            }
        }
        if (closeTerminal) {
            try {
                close();
            } catch (Throwable t) {
                // Ignore
            }
        }
    }

    private static void writeAfterRead(OutputStream out, int b, int pendingWrites) throws IOException {
        try {
            out.write(b);
        } catch (IOException | RuntimeException e) {
            if (pendingWrites == 0) {
                throw e;
            }
            try {
                flush(out);
            } catch (IOException | RuntimeException flushException) {
                if (flushException != e) {
                    e.addSuppressed(flushException);
                }
            }
            throw e;
        }
    }

    private static int readAfterWrite(InputStream in, OutputStream out) throws IOException {
        try {
            return in.read();
        } catch (IOException | RuntimeException e) {
            try {
                flush(out);
            } catch (IOException | RuntimeException flushException) {
                if (flushException != e) {
                    e.addSuppressed(flushException);
                }
            }
            throw e;
        }
    }

    private static void flush(OutputStream out) throws IOException {
        out.flush();
    }

    private static int available(InputStream in) {
        try {
            return in.available();
        } catch (IOException | RuntimeException e) {
            return NO_BATCH_FLUSH;
        }
    }
}
