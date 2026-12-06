/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.reader.impl;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import org.jline.keymap.KeyMap;
import org.jline.reader.Binding;
import org.jline.reader.Expander;
import org.jline.reader.History;
import org.jline.reader.LineReader;
import org.jline.reader.LineReader.Option;
import org.jline.reader.LineReader.SuggestionType;
import org.jline.reader.Reference;
import org.jline.reader.Widget;
import org.jline.reader.impl.completer.StringsCompleter;
import org.jline.reader.impl.history.DefaultHistory;
import org.jline.utils.AttributedString;
import org.jline.utils.Curses;
import org.jline.utils.InfoCmp.Capability;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Tests for the {@link LineReaderImpl}.
 */
class TerminalReaderTest extends ReaderTestSupport {

    @Override
    @BeforeEach
    public void setUp() throws Exception {
        super.setUp();
        reader.setHistory(createSeededHistory());
    }

    @Test
    void testReadline() {
        assertLine("Sample String", new TestBuffer("Sample String\n"));
    }

    @Test
    void testReadlineWithUnicode() {
        System.setProperty("input.encoding", StandardCharsets.UTF_8.name());
        assertLine("\u6771\u00E9\u00E8", new TestBuffer("\u6771\u00E9\u00E8\n"));
    }

    @Test
    void testReadlineWithMask() {
        mask = '*';
        assertLine("Sample String", new TestBuffer("Sample String\n"));
        assertTrue(this.out.toString().contains("*************"));
    }

    @Test
    void testMaskedInputIsNotHistoryExpanded() throws Exception {
        reader.getHistory().add("export TOKEN=s3cr3t");
        mask = '*';
        assertLine("pw!!", new TestBuffer("pw!!\n"), false);
        assertLine("p\\ss!-1", new TestBuffer("p\\ss!-1\n"), false);

        // a replayed command after a masked read must use the current call's callback
        reader.addCommandsInBuffer(Collections.singletonList("echo a\\b"));
        assertEquals("echo ab", reader.readLine());
    }

    @Test
    void testMaskedInputIsNotCompleted() throws IOException {
        reader.setCompleter(new StringsCompleter("secret-host", "secret-key"));
        reader.setOpt(Option.AUTO_LIST);
        reader.unsetOpt(Option.AUTO_MENU);
        reader.unsetOpt(Option.LIST_AMBIGUOUS);
        mask = '*';
        // Tab must neither insert the common prefix nor list the candidates
        assertBuffer("sec", new TestBuffer("sec\t"));
        assertBuffer("secret-", new TestBuffer("secret-\t"));
        assertFalse(AttributedString.stripAnsi(out.toString()).contains("secret-host"));

        // completion is unchanged for an unmasked read on the same reader
        mask = null;
        assertBuffer("secret-", new TestBuffer("sec\t"));
        assertBuffer("secret-", new TestBuffer("secret-\t"));
        assertTrue(AttributedString.stripAnsi(out.toString()).contains("secret-host"));
    }

    @Test
    void testMaskedInputHasNoHistoryAutosuggestion() {
        reader.getHistory().add("secret-host login");
        reader.setAutosuggestion(SuggestionType.HISTORY);
        mask = '*';
        assertLine("sec", new TestBuffer("sec\n"), false);
        // the suggestion must not be shown, and nothing may be left for the
        // autosuggestion accept widgets to insert into the hidden line
        assertFalse(out.toString().contains("ret-host login"));
        assertEquals("", reader.getTailTip());

        mask = null;
        assertLine("sec", new TestBuffer("sec\n"), false);
        assertTrue(out.toString().contains("ret-host login"));
    }

    @Test
    void testExpansion() {
        DefaultHistory history = new DefaultHistory(reader);
        reader.setVariable(LineReader.HISTORY_SIZE, 3);

        history.add("foo");
        history.add("dir");
        history.add("cd c:\\");
        history.add("mkdir monkey");

        Expander expander = new DefaultExpander();

        assertEquals("echo a!", expander.expandHistory(history, "echo a!"));
        assertEquals("mkdir monkey ; echo a!", expander.expandHistory(history, "!! ; echo a!"));
        assertEquals("echo ! a", expander.expandHistory(history, "echo ! a"));
        assertEquals("echo !\ta", expander.expandHistory(history, "echo !\ta"));

        assertEquals("mkdir barey", expander.expandHistory(history, "^monk^bar^"));
        assertEquals("mkdir barey", expander.expandHistory(history, "^monk^bar"));
        assertEquals("a^monk^bar", expander.expandHistory(history, "a^monk^bar"));

        assertEquals("mkdir monkey", expander.expandHistory(history, "!!"));
        assertEquals("echo echo a", expander.expandHistory(history, "echo !#a"));

        assertEquals("mkdir monkey", expander.expandHistory(history, "!mk"));
        try {
            expander.expandHistory(history, "!mz");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("!mz: event not found", e.getMessage());
        }

        assertEquals("mkdir monkey", expander.expandHistory(history, "!?mo"));
        assertEquals("mkdir monkey", expander.expandHistory(history, "!?mo?"));

        assertEquals("mkdir monkey", expander.expandHistory(history, "!-1"));
        assertEquals("cd c:\\", expander.expandHistory(history, "!-2"));
        assertEquals("cd c:\\", expander.expandHistory(history, "!3"));
        assertEquals("mkdir monkey", expander.expandHistory(history, "!4"));
        try {
            expander.expandHistory(history, "!20");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("!20: event not found", e.getMessage());
        }
        try {
            expander.expandHistory(history, "!-20");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("!-20: event not found", e.getMessage());
        }
    }

    @Test
    void testExpansionBombIsRejected() {
        DefaultHistory history = new DefaultHistory(reader);
        reader.setVariable(LineReader.HISTORY_SIZE, 3);
        history.add("mkdir monkey");

        Expander expander = new DefaultExpander();

        // a single "!#" still doubles the line built so far
        assertEquals("echo echo a", expander.expandHistory(history, "echo !#a"));

        // repeating "!#" doubles the accumulator each time; without a bound this
        // grows to 2^40 chars from a 81-byte line and exhausts the heap
        StringBuilder bomb = new StringBuilder("a");
        for (int i = 0; i < 40; i++) {
            bomb.append("!#");
        }
        String bombLine = bomb.toString();
        IllegalArgumentException e =
                assertThrows(IllegalArgumentException.class, () -> expander.expandHistory(history, bombLine));
        assertEquals("!#: expansion too large", e.getMessage());
    }

    @Test
    void testNumericExpansions() {
        DefaultHistory history = new DefaultHistory(reader);
        reader.setVariable(LineReader.HISTORY_SIZE, 3);

        // Seed history with three iterator:
        // 1 history1
        // 2 history2
        // 3 history3
        history.add("history1");
        history.add("history2");
        history.add("history3");

        Expander expander = new DefaultExpander();

        // Validate !n
        assertExpansionIllegalArgumentException(expander, history, "!0");
        assertEquals("history1", expander.expandHistory(history, "!1"));
        assertEquals("history2", expander.expandHistory(history, "!2"));
        assertEquals("history3", expander.expandHistory(history, "!3"));
        assertExpansionIllegalArgumentException(expander, history, "!4");

        // Validate !-n
        assertExpansionIllegalArgumentException(expander, history, "!-0");
        assertEquals("history3", expander.expandHistory(history, "!-1"));
        assertEquals("history2", expander.expandHistory(history, "!-2"));
        assertEquals("history1", expander.expandHistory(history, "!-3"));
        assertExpansionIllegalArgumentException(expander, history, "!-4");

        // Validate !!
        assertEquals("history3", expander.expandHistory(history, "!!"));

        // Add two new iterator. Because maxSize=3, history is:
        // 3 history3
        // 4 history4
        // 5 history5
        history.add("history4");
        history.add("history5");

        // Validate !n
        assertExpansionIllegalArgumentException(expander, history, "!0");
        assertExpansionIllegalArgumentException(expander, history, "!1");
        assertExpansionIllegalArgumentException(expander, history, "!2");
        assertEquals("history3", expander.expandHistory(history, "!3"));
        assertEquals("history4", expander.expandHistory(history, "!4"));
        assertEquals("history5", expander.expandHistory(history, "!5"));
        assertExpansionIllegalArgumentException(expander, history, "!6");

        // Validate !-n
        assertExpansionIllegalArgumentException(expander, history, "!-0");
        assertEquals("history5", expander.expandHistory(history, "!-1"));
        assertEquals("history4", expander.expandHistory(history, "!-2"));
        assertEquals("history3", expander.expandHistory(history, "!-3"));
        assertExpansionIllegalArgumentException(expander, history, "!-4");

        // Validate !!
        assertEquals("history5", expander.expandHistory(history, "!!"));
    }

    @Test
    void testArgsExpansion() {
        DefaultHistory history = new DefaultHistory(reader);
        reader.setVariable(LineReader.HISTORY_SIZE, 3);

        Expander expander = new DefaultExpander();

        // we can't go back to previous arguments if there are none
        try {
            expander.expandHistory(history, "!$");
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException e) {
            assertEquals("!$: event not found", e.getMessage());
        }

        // if no arguments were given, it should expand to the command itself
        history.add("ls");
        assertEquals("ls", expander.expandHistory(history, "!$"));

        // now we can expand to the last argument
        history.add("ls /home");
        assertEquals("/home", expander.expandHistory(history, "!$"));

        // we always take the last argument
        history.add("ls /home /etc");
        assertEquals("/etc", expander.expandHistory(history, "!$"));

        // make sure we don't add spaces accidentally
        history.add("ls /home  /foo ");
        assertEquals("/foo", expander.expandHistory(history, "!$"));
    }

    @Test
    void testIllegalExpansionDoesntCrashReadLine() {
        DefaultHistory history = new DefaultHistory();
        reader.setHistory(history);
        reader.setVariable(LineReader.BELL_STYLE, "audible");

        assertLine("!f", new TestBuffer("!f\n"));
        assertEquals(1, history.size());
    }

    @Test
    void testStoringHistory() {
        DefaultHistory history = new DefaultHistory();
        reader.setHistory(history);

        assertLine("foo ! bar", new TestBuffer("foo ! bar\n"));

        history.previous();
        assertEquals("foo ! bar", history.current());

        history = new DefaultHistory();
        reader.setHistory(history);
        assertLine("cd c:\\docs", new TestBuffer("cd c:\\\\docs\n"));

        history.previous();
        assertEquals("cd c:\\\\docs", history.current());
    }

    @Test
    void testExpansionAndHistoryWithEscapes() {

        /*
         * Tests the results of the ReaderImpl.readLine() call and the line
         * stored in history. For each input, it tests the with-expansion and
         * without-expansion case.
         */

        // \! (escaped expansion v1)
        assertLineAndHistory("echo ab!ef", "echo ab\\!ef", new TestBuffer("echo ab\\!ef\n"), true, "cd");

        assertLineAndHistory("echo ab\\!ef", "echo ab\\!ef", new TestBuffer("echo ab\\!ef\n"), false, "cd");

        // \!\! (escaped expansion v2)
        assertLineAndHistory("echo ab!!ef", "echo ab\\!\\!ef", new TestBuffer("echo ab\\!\\!ef\n"), true, "cd");

        assertLineAndHistory("echo ab\\!\\!ef", "echo ab\\!\\!ef", new TestBuffer("echo ab\\!\\!ef\n"), false, "cd");

        // !! (expansion)
        assertLineAndHistory("echo abcdef", "echo abcdef", new TestBuffer("echo ab!!ef\n"), true, "cd");

        assertLineAndHistory("echo ab!!ef", "echo ab!!ef", new TestBuffer("echo ab!!ef\n"), false, "cd");

        // \G (backslash no expansion)
        assertLineAndHistory("echo abcGdef", "echo abc\\Gdef", new TestBuffer("echo abc\\Gdef\n"), true, "cd");

        assertLineAndHistory("echo abc\\Gdef", "echo abc\\Gdef", new TestBuffer("echo abc\\Gdef\n"), false, "cd");

        // \^ (escaped expansion)
        assertLineAndHistory("^abc^def", "\\^abc^def", new TestBuffer("\\^abc^def\n"), true, "echo abc");

        assertLineAndHistory("\\^abc^def", "\\^abc^def", new TestBuffer("\\^abc^def\n"), false, "echo abc");

        // ^^ (expansion)
        assertLineAndHistory("echo def", "echo def", new TestBuffer("^abc^def\n"), true, "echo abc");

        assertLineAndHistory("^abc^def", "^abc^def", new TestBuffer("^abc^def\n"), false, "echo abc");
    }

    @Test
    void testStoringHistoryWithExpandEventsOff() {
        assertLineAndHistory("foo ! bar", "foo ! bar", new TestBuffer("foo ! bar\n"), false);
    }

    @Test
    void testBell() {
        reader.setVariable(LineReader.BELL_STYLE, "off");
        reader.beep();
        assertEquals(0, out.size(), "out should not have received bell");

        reader.setVariable(LineReader.BELL_STYLE, "audible");
        reader.beep();
        String bell = Curses.tputs(terminal.getStringCapability(Capability.bell));
        assertEquals(bell, out.toString(), "out should have received bell");
    }

    @Test
    void testCallbacks() {
        reader.getKeys().bind((Widget) () -> reader.getBuffer().clear(), "x");
        assertLine("", new TestBuffer("sample stringx\n"));
    }

    @Test
    void testDefaultBuffer() {
        in.setIn(new ByteArrayInputStream(new TestBuffer().enter().getBytes()));
        String line = reader.readLine(null, null, "foo");
        assertEquals("foo", line);
    }

    @Test
    void testReadBinding() {
        in.setIn(new ByteArrayInputStream(new TestBuffer("abcde").getBytes()));

        KeyMap<Binding> map = new KeyMap<>();
        map.bind(new Reference("foo"), "bc");
        map.bind(new Reference("bar"), "e");

        Binding b = reader.readBinding(map);
        assertEquals(new Reference("foo"), b);
        assertEquals("bc", reader.getLastBinding());
        b = reader.readBinding(map);
        assertEquals(new Reference("bar"), b);
        assertEquals("e", reader.getLastBinding());
        b = reader.readBinding(map);
        assertNull(b);
    }

    private History createSeededHistory() {
        History history = new DefaultHistory();
        history.add("dir");
        history.add("cd c:\\");
        history.add("mkdir monkey");
        return history;
    }

    private void assertLineAndHistory(
            String expectedLine,
            String expectedHistory,
            TestBuffer input,
            boolean expandEvents,
            String... historyItems) {
        DefaultHistory history = new DefaultHistory();
        reader.setHistory(history);
        if (historyItems != null) {
            for (String historyItem : historyItems) {
                history.add(historyItem);
            }
        }
        if (expandEvents) {
            reader.unsetOpt(Option.DISABLE_EVENT_EXPANSION);
        } else {
            reader.setOpt(Option.DISABLE_EVENT_EXPANSION);
        }
        assertLine(expectedLine, input, false);
        history.previous();
        assertEquals(expectedHistory, history.current());
    }

    /**
     * Validates that an 'event not found' IllegalArgumentException is thrown
     * for the expansion event.
     */
    private void assertExpansionIllegalArgumentException(Expander expander, History history, String event) {
        try {
            expander.expandHistory(history, event);
            fail("Expected IllegalArgumentException for " + event);
        } catch (IllegalArgumentException e) {
            assertEquals(event + ": event not found", e.getMessage());
        }
    }
}
