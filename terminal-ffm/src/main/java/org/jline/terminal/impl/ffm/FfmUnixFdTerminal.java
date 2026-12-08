/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl.ffm;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.function.IntUnaryOperator;

import org.jline.terminal.Attributes;
import org.jline.terminal.Size;
import org.jline.terminal.Sized;
import org.jline.terminal.impl.AbstractUnixFdTerminal;
import org.jline.terminal.spi.TerminalProvider;

/**
 * FFM-based terminal backed by arbitrary native tty file descriptors.
 *
 * <p>Used when file descriptors are received from another process (e.g. via SCM_RIGHTS)
 * rather than being the process's own stdin/stdout.</p>
 */
class FfmUnixFdTerminal extends AbstractUnixFdTerminal {

    @SuppressWarnings({"this-escape", "squid:S107"})
    FfmUnixFdTerminal(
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
            boolean closeFds)
            throws IOException {
        super(
                provider,
                name,
                type,
                inFd,
                outFd,
                encoding,
                inputEncoding,
                outputEncoding,
                nativeSignals,
                signalHandler,
                closeFds,
                CLibrary.getAttributes(inFd));
    }

    @Override
    protected IntUnaryOperator createPollFunction() {
        try {
            CLibrary.pollForInput(inFd, 0);
            return timeoutMs -> CLibrary.pollForInput(inFd, timeoutMs);
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    protected Attributes doGetAttributes() {
        return CLibrary.getAttributes(inFd);
    }

    @Override
    protected void doSetAttributes(Attributes attr) {
        CLibrary.setAttributes(inFd, attr);
    }

    @Override
    protected Size doGetSize() {
        return CLibrary.getTerminalSize(outFd);
    }

    @Override
    protected void doSetSize(Sized size) {
        CLibrary.setTerminalSize(outFd, size);
    }
}
