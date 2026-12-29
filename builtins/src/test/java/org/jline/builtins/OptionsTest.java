/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.builtins;

/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.jline.builtins.Options.HelpException;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.AttributedString;
import org.jline.utils.AttributedStyle;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OptionsTest {

    @Test
    void testOptions() {
        final String[] usage = {
            "test - test Options usage",
            "  text before Usage: is displayed when usage() is called and no error has occurred.",
            "  so can be used as a simple help message.",
            "",
            "Usage: testOptions [OPTION]... PATTERN [FILES]...",
            "  Output control: arbitary non-option text can be included.",
            "  -? --help                show help",
            "  -c --count=COUNT           show COUNT lines",
            "  -h --no-filename         suppress the prefixing filename on output",
            "  -q --quiet, --silent     suppress all normal output",
            "     --binary-files=TYPE   assume that binary files are TYPE",
            "                           TYPE is 'binary', 'text', or 'without-match'",
            "  -I                       equivalent to --binary-files=without-match",
            "  -d --directories=ACTION  how to handle directories (default=skip)",
            "                           ACTION is 'read', 'recurse', or 'skip'",
            "  -D --devices=ACTION      how to handle devices, FIFOs and sockets",
            "                           ACTION is 'read' or 'skip'",
            "  -R, -r --recursive       equivalent to --directories=recurse"
        };

        Options opt =
                Options.compile(usage).parse("test -c 2 --binary-files=foo --binary-files bar pattern".split("\\s"));
        assertTrue(opt.isSet("count"));
        assertEquals(2, opt.getNumber("count"));
        assertFalse(opt.isSet("no-filename"));
        assertTrue(opt.isSet("binary-files"));
        assertEquals(List.of("foo", "bar"), opt.getList("binary-files"));
        assertEquals(List.of("test", "pattern"), opt.args());
    }

    @Test
    void testColor() throws IOException {
        final String[] usage = {
            "test - test Options usage",
            "  text before Usage: is displayed when usage() is called and no error has occurred.",
            "  so can be used as a simple help message.",
            "",
            "Usage: testOptions [OPTION]... PATTERN [FILES]...",
            "  Output control: arbitary non-option text can be included.",
            "  -? --help                show help",
            "  -c --count=COUNT         show COUNT lines",
            "  -h --no-filename         suppress the prefixing filename on output",
            "  -q --quiet, --silent     suppress all normal output",
            "     --binary-files=TYPE   assume that binary files are TYPE",
            "                           TYPE is 'binary', 'text', or 'without-match'",
            "  -I                       equivalent to --binary-files=without-match",
            "  -d --directories=ACTION  how to handle directories (default=skip)",
            "                           ACTION is 'read', 'recurse', or 'skip'",
            "  -D --devices=ACTION      how to handle devices, FIFOs and sockets",
            "                           ACTION is 'read' or 'skip'",
            "  -R, -r --recursive       equivalent to --directories=recurse"
        };

        String inputString = "";
        InputStream inputStream = new ByteArrayInputStream(inputString.getBytes());
        Terminal terminal =
                TerminalBuilder.builder().streams(inputStream, System.out).build();

        AttributedString as = HelpException.highlight(String.join("\n", usage), HelpException.defaultStyle());
        assertNotNull(as);
        as.print(terminal);
    }

    @Test
    void testSingleDigitOptions() {
        // Test that single digit options like -1 are recognized as options, not arguments
        final String[] usage = {
            "ls - list files",
            "Usage: ls [OPTIONS] [PATTERNS...]",
            "  -? --help                show help",
            "  -1                       list one entry per line",
            "  -l                       long listing",
            "  -a                       list entries starting with ."
        };

        // Test that -1 is recognized as an option
        Options opt = Options.compile(usage).parse("ls -1".split("\\s"));
        assertTrue(opt.isSet("1"), "Option -1 should be recognized as an option");
        assertEquals(List.of("ls"), opt.args());

        // Test that -1 combined with other options works
        opt = Options.compile(usage).parse("ls -1a".split("\\s"));
        assertTrue(opt.isSet("1"), "Option -1 should be recognized in combined options");
        assertTrue(opt.isSet("a"), "Option -a should be recognized in combined options");

        // Test that multi-digit negative numbers are still treated as arguments
        opt = Options.compile(usage).parse("ls -123".split("\\s"));
        assertFalse(opt.isSet("1"), "Multi-digit -123 should not be treated as option -1");
        assertEquals(List.of("ls", "-123"), opt.args());
    }

    @Test
    void testControlCharactersInHelpMessage() {
        // Help text reaches the terminal through highlight(), highlightSyntax() and
        // highlightComment(), so none of them may pass an escape sequence through.
        String help = "myscript - notes\u001b]0;pwned\u0007\n" + "Usage: myscript \u001b]52;c;cHduZWQ=\u0007[OPTION]\n"
                + "  -v --verbose             be verbose \u001b[2J\n";

        AttributedString as = HelpException.highlight(help, HelpException.defaultStyle());
        assertFalse(as.toString().contains("\u001b"), "escape left in highlighted help: " + as.toString());
        assertFalse(as.toString().contains("\u0007"), "BEL left in highlighted help: " + as.toString());
        assertTrue(as.toString().contains("myscript - notes"));
        assertTrue(as.toString().contains("[OPTION]"), "argument dropped from highlighted help: " + as.toString());
        assertTrue(as.toString().contains("be verbose"));

        AttributedString syntax =
                HelpException.highlightSyntax("  myscript \u001b]0;pwned\u0007[OPTION]", HelpException.defaultStyle());
        assertFalse(syntax.toString().contains("\u001b"), "escape left in highlighted syntax: " + syntax);
        assertTrue(syntax.toString().contains("myscript"), "command dropped from highlighted syntax: " + syntax);
        assertTrue(syntax.toString().contains("[OPTION]"), "argument dropped from highlighted syntax: " + syntax);

        AttributedString comment = HelpException.highlightComment("be verbose \u001b[2J", HelpException.defaultStyle());
        assertFalse(comment.toString().contains("\u001b"), "escape left in highlighted comment: " + comment);
        assertTrue(comment.toString().contains("be verbose"), "text dropped from highlighted comment: " + comment);
    }

    @Test
    void testEscapeSequenceStraddlingSyntaxCommentSplit() {
        // highlight() splits each usage line at the last double space. Two spaces inside an OSC
        // payload put that split inside the sequence, so the message has to be parsed before it is
        // split or the tail of the payload, BEL included, is emitted as text.
        AttributedString as = HelpException.highlight(
                "Usage: \u001b]0;12345678901234567890  payload\u0007\n", HelpException.defaultStyle());
        assertFalse(as.toString().contains("\u001b"), "escape left across the split: " + as.toString());
        assertFalse(as.toString().contains("\u0007"), "BEL left across the split: " + as.toString());
        assertFalse(as.toString().contains("payload"), "OSC payload left across the split: " + as.toString());

        // The same split must not drop the style an SGR sequence opened before it: the whole run up
        // to the reset stays red, across the syntax/comment boundary.
        AttributedString sgr = HelpException.highlight(
                "Usage: \u001b[31m12345678901234567890  456\u001b[0m\n", HelpException.defaultStyle());
        int red = sgr.toString().indexOf("456");
        assertTrue(red > 0, "text dropped across the split: " + sgr.toString());
        assertEquals(
                AttributedStyle.DEFAULT.foreground(AttributedStyle.RED),
                sgr.styleAt(red),
                "style lost across the split: " + sgr.toAnsi());
    }
}
