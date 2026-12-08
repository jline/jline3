/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl.jni;

import java.io.IOException;
import java.nio.charset.Charset;
import java.util.function.IntUnaryOperator;

import org.jline.nativ.CLibrary;
import org.jline.terminal.Attributes;
import org.jline.terminal.Size;
import org.jline.terminal.Sized;
import org.jline.terminal.impl.AbstractUnixFdTerminal;
import org.jline.terminal.impl.TermiosMapping;
import org.jline.terminal.spi.TerminalProvider;

import static org.jline.terminal.impl.TermiosData.TCSANOW;

/**
 * JNI-based terminal backed by arbitrary native tty file descriptors.
 *
 * <p>Used when file descriptors are received from another process (e.g. via SCM_RIGHTS)
 * rather than being the process's own stdin/stdout.</p>
 */
class JniUnixFdTerminal extends AbstractUnixFdTerminal {

    private final TermiosMapping mapping;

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
                readTermiosAttributes(mapping, inFd));
        this.mapping = mapping;
    }

    private static Attributes readTermiosAttributes(TermiosMapping mapping, int inFd) {
        CLibrary.Termios tios = new CLibrary.Termios();
        CLibrary.tcgetattr(inFd, tios);
        return mapping.toAttributes(JniNativePty.fromNativeTermios(tios));
    }

    @Override
    protected IntUnaryOperator createPollFunction() {
        try {
            CLibrary.pollForInput(inFd, 0);
            return timeoutMs -> CLibrary.pollForInput(inFd, timeoutMs);
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    @Override
    protected Attributes doGetAttributes() {
        CLibrary.Termios tios = new CLibrary.Termios();
        CLibrary.tcgetattr(inFd, tios);
        return mapping.toAttributes(JniNativePty.fromNativeTermios(tios));
    }

    @Override
    protected void doSetAttributes(Attributes attr) {
        CLibrary.Termios tios = new CLibrary.Termios();
        CLibrary.tcgetattr(inFd, tios);
        JniNativePty.applyAttributes(tios, attr);
        CLibrary.tcsetattr(inFd, TCSANOW, tios);
    }

    @Override
    protected Size doGetSize() {
        CLibrary.WinSize sz = new CLibrary.WinSize();
        CLibrary.ioctl(outFd, CLibrary.TIOCGWINSZ, sz);
        return Size.of(sz.ws_col, sz.ws_row);
    }

    @Override
    protected void doSetSize(Sized size) {
        CLibrary.WinSize sz = new CLibrary.WinSize((short) size.getRows(), (short) size.getColumns());
        CLibrary.ioctl(outFd, CLibrary.TIOCSWINSZ, sz);
    }
}
