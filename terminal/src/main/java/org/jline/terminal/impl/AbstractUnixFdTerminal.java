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
import java.nio.charset.Charset;
import java.util.function.IntUnaryOperator;

import org.jline.terminal.Attributes;
import org.jline.terminal.Size;
import org.jline.terminal.Sized;
import org.jline.terminal.spi.TerminalProvider;
import org.jline.utils.NonCloseableInputStream;
import org.jline.utils.NonCloseableOutputStream;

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
public abstract class AbstractUnixFdTerminal extends AbstractUnixSysTerminal {

    protected final int inFd;
    protected final int outFd;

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
        super(
                provider,
                null,
                name,
                type,
                encoding,
                inputEncoding,
                outputEncoding,
                nativeSignals,
                signalHandler,
                originalAttributes,
                buildRawInput(inFd, closeFds),
                buildRawOutput(inFd, outFd, closeFds));
        this.inFd = inFd;
        this.outFd = outFd;
    }

    private static InputStream buildRawInput(int inFd, boolean closeFds) {
        FileDescriptor fd = AbstractPty.newDescriptor(inFd);
        InputStream rawIn = new FileInputStream(fd);
        InputStream wrapped = new EioToEofInputStream(rawIn);
        return closeFds ? wrapped : new NonCloseableInputStream(wrapped);
    }

    private static OutputStream buildRawOutput(int inFd, int outFd, boolean closeFds) {
        FileDescriptor fd = AbstractPty.newDescriptor(outFd);
        OutputStream rawOut = new FileOutputStream(fd);
        // When !closeFds or sharing the same fd as input, prevent double-close
        return (!closeFds || inFd == outFd) ? new NonCloseableOutputStream(rawOut) : rawOut;
    }

    /**
     * Creates a poll function for non-blocking input readiness.
     *
     * <p>When non-null, the returned function is passed to
     * {@link org.jline.utils.NonBlockingInputStream#setPollFunction(IntUnaryOperator)} so the
     * pump thread can use short-timeout polls instead of an indefinite blocking
     * read. Return {@code null} to fall back to blocking reads.</p>
     *
     * @return {@code (timeoutMs) → poll result}: positive if data is ready,
     *         0 on timeout, negative on error; or {@code null} if poll is not available
     */
    @Override
    protected abstract IntUnaryOperator createPollFunction();

    protected abstract Attributes doGetAttributes();

    protected abstract void doSetAttributes(Attributes attr);

    protected abstract Size doGetSize();

    protected abstract void doSetSize(Sized size);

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
