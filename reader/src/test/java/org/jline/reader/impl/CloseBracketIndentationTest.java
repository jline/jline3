/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.reader.impl;

import org.jline.reader.LineReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests how typing a closing bracket interacts with {@link LineReader#INDENTATION}.
 */
class CloseBracketIndentationTest extends ReaderTestSupport {

    @BeforeEach
    void enableIndentation() {
        DefaultParser parser = new DefaultParser();
        parser.setEofOnUnclosedBracket(
                DefaultParser.Bracket.CURLY, DefaultParser.Bracket.ROUND, DefaultParser.Bracket.SQUARE);
        reader.setParser(parser);
        reader.setVariable(LineReader.INDENTATION, 2);
        reader.setVariable(LineReader.SECONDARY_PROMPT_PATTERN, "");
    }

    @Test
    void keepsSpacesTypedBeforeClosingBracket() throws Exception {
        String[] lines = {"{ it * 2 }", "{ it * 2   }", "{ it * 2}", "foo( x )", "[1, 2 ]"};
        for (String line : lines) {
            assertBuffer(line, new TestBuffer(line));
        }
        reader.setVariable(LineReader.BLINK_MATCHING_PAREN, 0);
        for (String line : lines) {
            assertBuffer(line, new TestBuffer(line));
        }
    }

    @Test
    void keepsSpacesInsideStringWithoutBlink() throws Exception {
        reader.setVariable(LineReader.BLINK_MATCHING_PAREN, 0);
        assertBuffer("\"a }\"", new TestBuffer("\"a }\""));
    }

    @Test
    void keepsSpacesOnLaterLine() throws Exception {
        assertBuffer("foo {\n  bar( x )", new TestBuffer("foo {\rbar( x )"));
    }

    @Test
    void outdentsClosingBracketOnIndentedLine() throws Exception {
        assertBuffer("foo {\n}", new TestBuffer("foo {\r}"));
        reader.setVariable(LineReader.BLINK_MATCHING_PAREN, 0);
        assertBuffer("foo {\n}", new TestBuffer("foo {\r}"));
    }

    @Test
    void keepsCursorAfterBracketTypedAtStart() throws Exception {
        reader.setVariable(LineReader.BLINK_MATCHING_PAREN, 0);
        assertBuffer(")xabc", new TestBuffer("abc\u0001)x"));
    }
}
