/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl;

import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.Charset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

import org.jline.terminal.Attributes;
import org.jline.terminal.Cursor;
import org.jline.terminal.Size;
import org.jline.terminal.Sized;
import org.jline.terminal.spi.SystemStream;
import org.jline.terminal.spi.TerminalProvider;
import org.jline.utils.FastBufferedOutputStream;
import org.jline.utils.NonBlocking;
import org.jline.utils.NonBlockingInputStream;
import org.jline.utils.NonBlockingReader;
import org.jline.utils.NonCloseableInputStream;
import org.jline.utils.NonCloseableOutputStream;
import org.jline.utils.OSUtils;
import org.jline.utils.ShutdownHooks;
import org.jline.utils.ShutdownHooks.Task;

/**
 * Base class for terminals backed by arbitrary native tty file descriptors.
 *
 * <p>Used when file descriptors are received from another process (e.g. via SCM_RIGHTS)
 * rather than being the process's own stdin/stdout.</p>
 *
 * <p>Subclasses implement four platform-specific operations:</p>
 * <ul>
 *   <li>{@link #doGetAttributes()}</li>
 *   <li>{@link #doSetAttributes(Attributes)}</li>
 *   <li>{@link #doGetSize()}</li>
 *   <li>{@link #doSetSize(Sized)}</li>
 * </ul>
 * <p>and optionally override {@link #createPollFunction()} to provide non-blocking
 * input readiness checks.</p>
 */
public abstract class AbstractUnixFdTerminal extends AbstractTerminal {

    protected final int inFd;
    protected final int outFd;
    private final TerminalProvider provider;
    private final boolean closeFds;
    private final boolean nativeSignals;
    private final Attributes originalAttributes;
    private volatile Attributes cachedAttributes;
    private final NonBlockingInputStream input;
    private final OutputStream output;
    private final NonBlockingReader reader;
    private final PrintWriter writer;
    final Map<Signal, Object> nativeHandlers = new ConcurrentHashMap<>();
    private final Task closer;
    private final boolean pollAvailable;

    @SuppressWarnings({"this-escape", "squid:S107"})
    protected AbstractUnixFdTerminal(
            TerminalProvider provider,
            String name,
            String type,
            int inFd,
            int outFd,
            Charset encoding,
            Charset inputEncoding,
            Charset outputEncoding,
            boolean nativeSignals,
            SignalHandler signalHandler,
            boolean closeFds,
            Attributes originalAttributes)
            throws IOException {
        super(name, type, encoding, inputEncoding, outputEncoding, signalHandler);
        this.provider = provider;
        this.inFd = inFd;
        this.outFd = outFd;
        this.closeFds = closeFds;
        this.nativeSignals = nativeSignals;
        this.originalAttributes = originalAttributes;
        this.cachedAttributes = new Attributes(originalAttributes);

        FileDescriptor inFileDesc = AbstractPty.newDescriptor(inFd);
        FileDescriptor outFileDesc = (inFd == outFd) ? inFileDesc : AbstractPty.newDescriptor(outFd);

        InputStream rawIn = new FileInputStream(inFileDesc);
        InputStream wrappedIn = new EioToEofInputStream(rawIn);
        if (!closeFds) {
            wrappedIn = new NonCloseableInputStream(wrappedIn);
        }
        this.input = NonBlocking.nonBlocking(getName(), wrappedIn);
        IntUnaryOperator pollFn = createPollFunction();
        if (pollFn != null) {
            this.input.setPollFunction(pollFn);
            this.pollAvailable = true;
        } else {
            this.pollAvailable = false;
        }

        OutputStream rawOut = new FileOutputStream(outFileDesc);
        if (!closeFds) {
            rawOut = new NonCloseableOutputStream(rawOut);
        }
        this.output = new FastBufferedOutputStream(rawOut);
        this.reader = NonBlocking.nonBlocking(getName(), input, inputEncoding());
        this.writer = new PrintWriter(new OutputStreamWriter(output, outputEncoding()));

        parseInfoCmp();

        if (nativeSignals) {
            for (Signal signal : Signal.values()) {
                Object nativeHandler;
                if (signalHandler == SignalHandler.SIG_DFL) {
                    nativeHandler = provider.registerDefaultSignal(signal.name());
                } else {
                    nativeHandler = provider.registerSignal(signal.name(), () -> raise(signal));
                }
                if (nativeHandler != null) {
                    nativeHandlers.put(signal, nativeHandler);
                }
            }
        }

        closer = this::close;
        ShutdownHooks.add(closer);
    }

    /**
     * Creates a poll function for non-blocking input readiness.
     *
     * <p>When non-null, the returned function is passed to
     * {@link NonBlockingInputStream#setPollFunction(IntUnaryOperator)} so the
     * pump thread can use short-timeout polls instead of an indefinite blocking
     * read. Return {@code null} to fall back to blocking reads.</p>
     *
     * @return {@code (timeoutMs) → poll result}: positive if data is ready,
     *         0 on timeout, negative on error; or {@code null} if poll is not available
     */
    protected abstract IntUnaryOperator createPollFunction();

    protected abstract Attributes doGetAttributes();

    protected abstract void doSetAttributes(Attributes attr);

    protected abstract Size doGetSize();

    protected abstract void doSetSize(Sized size);

    @Override
    public SignalHandler handle(Signal signal, SignalHandler handler) {
        SignalHandler prev = super.handle(signal, handler);
        if (nativeSignals && prev != handler) {
            Object previousNative = nativeHandlers.remove(signal);
            if (previousNative != null) {
                provider.unregisterSignal(signal.name(), previousNative);
            }
            Object nativeHandler;
            if (handler == SignalHandler.SIG_DFL) {
                nativeHandler = provider.registerDefaultSignal(signal.name());
            } else {
                nativeHandler = provider.registerSignal(signal.name(), () -> raise(signal));
            }
            if (nativeHandler != null) {
                nativeHandlers.put(signal, nativeHandler);
            }
        }
        return prev;
    }

    @Override
    protected boolean hasPollSupport() {
        return pollAvailable;
    }

    @Override
    public Attributes getAttributes() {
        checkClosed();
        Attributes attr = doGetAttributes();
        cachedAttributes = attr;
        return attr;
    }

    @Override
    public void setAttributes(Attributes attr) {
        checkClosed();
        doSetAttributes(attr);
        cachedAttributes = new Attributes(attr);
    }

    @Override
    public Size getSize() {
        checkClosed();
        return doGetSize();
    }

    @Override
    public void setSize(Sized size) {
        checkClosed();
        doSetSize(size);
    }

    @Override
    public NonBlockingReader reader() {
        checkClosed();
        return reader;
    }

    @Override
    public PrintWriter writer() {
        checkClosed();
        return writer;
    }

    @Override
    public InputStream input() {
        checkClosed();
        return input;
    }

    @Override
    public OutputStream output() {
        checkClosed();
        return output;
    }

    @Override
    public TerminalProvider getProvider() {
        return provider;
    }

    @Override
    public SystemStream getSystemStream() {
        return null;
    }

    @Override
    public Cursor getCursorPosition(IntConsumer discarded) {
        return CursorSupport.getCursorPosition(this, discarded);
    }

    @Override
    protected void doClose() throws IOException {
        writer.flush();
        ShutdownHooks.remove(closer);
        try {
            if (nativeSignals) {
                for (Map.Entry<Signal, Object> entry : nativeHandlers.entrySet()) {
                    try {
                        provider.unregisterSignal(entry.getKey().name(), entry.getValue());
                    } catch (Exception ignore) {
                        // best-effort cleanup
                    }
                }
            }
        } finally {
            try {
                super.doClose();
            } finally {
                try {
                    doSetAttributes(originalAttributes);
                } catch (Exception ignore) {
                    // best-effort attribute restore
                } finally {
                    try {
                        input.close();
                    } finally {
                        try {
                            reader.close();
                        } finally {
                            output.close();
                        }
                    }
                }
            }
        }
    }

    /**
     * Validates that the given file descriptors can be used to create a terminal.
     *
     * <p>Providers call this before constructing the terminal to get a uniform error message.
     * The {@code isTty} predicate is provider-specific (FFM and JNI use different native calls).</p>
     *
     * @param isTty   predicate that returns {@code true} when the fd is an open tty
     * @param inFd    input file descriptor to check
     * @param outFd   output file descriptor to check ({@code inFd} is accepted as a shortcut
     *                for a bidirectional fd)
     * @throws UnsupportedOperationException on Windows
     * @throws IOException if a descriptor is not a tty
     */
    public static void checkFdSupport(IntPredicate isTty, int inFd, int outFd) throws IOException {
        if (OSUtils.IS_WINDOWS) {
            throw new UnsupportedOperationException("fd terminals are not supported on Windows");
        }
        if (!isTty.test(inFd)) {
            throw new IOException("File descriptor " + inFd + " is not a tty");
        }
        if (outFd != inFd && !isTty.test(outFd)) {
            throw new IOException("File descriptor " + outFd + " is not a tty");
        }
    }

    /** Converts EIO (tty hangup on Linux) to EOF instead of propagating the IOException. */
    protected static class EioToEofInputStream extends FilterInputStream {

        protected EioToEofInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            try {
                return in.read();
            } catch (IOException e) {
                return -1;
            }
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            try {
                return in.read(b, off, len);
            } catch (IOException e) {
                return -1;
            }
        }
    }
}
