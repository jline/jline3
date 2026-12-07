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
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jline.utils.NonBlockingReader;

/**
 * Separates solicited terminal replies from ordinary input on the same reader.
 *
 * <p>Probe reads must be made sequentially by a single probing thread; ordinary
 * input reads may happen concurrently because they only touch the synchronized
 * pending queue.</p>
 */
final class TerminalProbeReader extends NonBlockingReader {
    static final Pattern DA2 = Pattern.compile("\033\\[>\\d+;\\d+;\\d+c");
    static final Pattern CURSOR = Pattern.compile("\033\\[\\d+;\\d+R");
    static final Pattern DA1 = Pattern.compile("\033\\[\\??\\d+(?:;\\d+)*+c");
    static final Pattern[] MODES = {
        DA2, DA1, Pattern.compile("\033\\[\\?\\d+u"), Pattern.compile("\033\\[\\?\\d+;[0-4]\\$y")
    };

    static boolean isDa1(String reply) {
        return reply != null && DA1.matcher(reply).matches();
    }

    private static final int MAX_REPLY_LENGTH = 200;

    private final NonBlockingReader delegate;
    private final Deque<Character> pending = new ArrayDeque<>();
    private final StringBuilder incompleteCandidate = new StringBuilder();

    TerminalProbeReader(NonBlockingReader delegate) {
        this.delegate = delegate;
    }

    String readReply(long deadline, Pattern... replies) throws IOException {
        StringBuilder candidate = new StringBuilder(incompleteCandidate);
        incompleteCandidate.setLength(0);
        Matcher[] matchers = new Matcher[replies.length];
        for (int i = 0; i < replies.length; i++) {
            matchers[i] = replies[i].matcher(candidate);
        }
        try {
            int c;
            while ((c = AbstractTerminal.readProbeChar(delegate, deadline)) >= 0) {
                if (c == '\033') {
                    preserve(candidate);
                }
                candidate.append((char) c);
                boolean needsMoreInput = false;
                for (Matcher matcher : matchers) {
                    if (matcher.reset(candidate).matches()) {
                        String reply = candidate.toString();
                        candidate.setLength(0);
                        return reply;
                    }
                    needsMoreInput |= matcher.hitEnd();
                }
                if (!needsMoreInput || candidate.length() == MAX_REPLY_LENGTH) {
                    preserve(candidate);
                }
            }
            return null;
        } finally {
            incompleteCandidate.append(candidate);
        }
    }

    void drainReplies(long deadline, Pattern... replies) {
        try {
            while (readReply(deadline, replies) != null) {
                // Consume only complete replies while the terminal remains in probe mode.
            }
        } catch (IOException ignored) {
            // Best-effort drain; errors are expected when the stream is closed.
        } finally {
            preserve(incompleteCandidate);
        }
    }

    private void preserve(StringBuilder input) {
        if (input.length() == 0) {
            return;
        }
        synchronized (pending) {
            for (int i = 0; i < input.length(); i++) {
                pending.addLast(input.charAt(i));
            }
        }
        input.setLength(0);
    }

    @Override
    protected int read(long timeout, boolean isPeek) throws IOException {
        checkClosed();
        synchronized (pending) {
            if (!pending.isEmpty()) {
                return isPeek ? pending.getFirst() : pending.removeFirst();
            }
        }
        return isPeek ? delegate.peek(timeout) : delegate.read(timeout);
    }

    @Override
    public int readBuffered(char[] buffer, int offset, int length, long timeout) throws IOException {
        checkClosed();
        Objects.checkFromIndexSize(offset, length, buffer.length);
        if (length == 0) {
            return 0;
        }
        synchronized (pending) {
            int count = Math.min(length, pending.size());
            if (count > 0) {
                for (int i = 0; i < count; i++) {
                    buffer[offset + i] = pending.removeFirst();
                }
                return count;
            }
        }
        return delegate.readBuffered(buffer, offset, length, timeout);
    }

    @Override
    public int available() {
        synchronized (pending) {
            return pending.size() + delegate.available();
        }
    }

    @Override
    public void shutdown() {
        delegate.shutdown();
    }

    @Override
    public void close() throws IOException {
        super.close();
        delegate.close();
    }
}
