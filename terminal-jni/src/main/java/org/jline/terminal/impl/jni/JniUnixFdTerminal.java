/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl.jni;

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

import org.jline.nativ.CLibrary;
import org.jline.terminal.Attributes;
import org.jline.terminal.Cursor;
import org.jline.terminal.Size;
import org.jline.terminal.Sized;
import org.jline.terminal.impl.AbstractPty;
import org.jline.terminal.impl.AbstractTerminal;
import org.jline.terminal.impl.CursorSupport;
import org.jline.terminal.impl.TermiosMapping;
import org.jline.terminal.spi.SystemStream;
import org.jline.terminal.spi.TerminalProvider;
import org.jline.utils.FastBufferedOutputStream;
import org.jline.utils.NonBlocking;
import org.jline.utils.NonBlockingInputStream;
import org.jline.utils.NonBlockingReader;
import org.jline.utils.NonCloseableInputStream;
import org.jline.utils.NonCloseableOutputStream;
import org.jline.utils.ShutdownHooks;
import org.jline.utils.ShutdownHooks.Task;

import static org.jline.terminal.impl.TermiosData.TCSANOW;

/**
 * JNI-based terminal backed by arbitrary native tty file descriptors.
 *
 * <p>Used when file descriptors are received from another process (e.g. via SCM_RIGHTS)
 * rather than being the process's own stdin/stdout.</p>
 */
class JniUnixFdTerminal extends AbstractTerminal {

    private final TerminalProvider provider;
    private final TermiosMapping mapping;
    private final int inFd;
    private final int outFd;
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
    JniUnixFdTerminal(
            TerminalProvider provider,
            TermiosMapping mapping,
            String name,
            String type,
            int inFd,
            int outFd,
            Charset encoding,
            Charset inputEncoding,
            Charset outputEncoding,
            boolean nativeSignals,
            SignalHandler signalHandler,
            boolean closeFds)
            throws IOException {
        super(name, type, encoding, inputEncoding, outputEncoding, signalHandler);
        this.provider = provider;
        this.mapping = mapping;
        this.inFd = inFd;
        this.outFd = outFd;
        this.closeFds = closeFds;
        this.nativeSignals = nativeSignals;
        this.originalAttributes = readAttributes();
        this.cachedAttributes = new Attributes(originalAttributes);

        FileDescriptor inFileDesc = AbstractPty.newDescriptor(inFd);
        FileDescriptor outFileDesc = (inFd == outFd) ? inFileDesc : AbstractPty.newDescriptor(outFd);

        InputStream rawIn = new FileInputStream(inFileDesc);
        InputStream wrappedIn = new EioToEofInputStream(rawIn);
        if (!closeFds) {
            wrappedIn = new NonCloseableInputStream(wrappedIn);
        }
        this.input = NonBlocking.nonBlocking(getName(), wrappedIn);
        boolean pollOk;
        try {
            CLibrary.pollForInput(inFd, 0);
            pollOk = true;
        } catch (UnsatisfiedLinkError e) {
            pollOk = false;
        }
        this.pollAvailable = pollOk;
        if (pollAvailable) {
            this.input.setPollFunction(timeoutMs -> CLibrary.pollForInput(inFd, timeoutMs));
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

    private Attributes readAttributes() {
        CLibrary.Termios tios = new CLibrary.Termios();
        CLibrary.tcgetattr(inFd, tios);
        return mapping.toAttributes(JniNativePty.fromNativeTermios(tios));
    }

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
        return readAttributes();
    }

    @Override
    public void setAttributes(Attributes attr) {
        checkClosed();
        CLibrary.Termios tios = new CLibrary.Termios();
        CLibrary.tcgetattr(inFd, tios);
        JniNativePty.applyAttributes(tios, attr);
        CLibrary.tcsetattr(inFd, TCSANOW, tios);
        cachedAttributes = new Attributes(attr);
    }

    @Override
    public Size getSize() {
        checkClosed();
        CLibrary.WinSize sz = new CLibrary.WinSize();
        CLibrary.ioctl(outFd, CLibrary.TIOCGWINSZ, sz);
        return Size.of(sz.ws_col, sz.ws_row);
    }

    @Override
    public void setSize(Sized size) {
        checkClosed();
        CLibrary.WinSize sz = new CLibrary.WinSize((short) size.getRows(), (short) size.getColumns());
        CLibrary.ioctl(outFd, CLibrary.TIOCSWINSZ, sz);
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
                    CLibrary.Termios tios = new CLibrary.Termios();
                    CLibrary.tcgetattr(inFd, tios);
                    JniNativePty.applyAttributes(tios, originalAttributes);
                    CLibrary.tcsetattr(inFd, TCSANOW, tios);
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

    /** Converts EIO (tty hangup on Linux) to EOF instead of propagating the IOException. */
    private static class EioToEofInputStream extends FilterInputStream {

        EioToEofInputStream(InputStream in) {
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
