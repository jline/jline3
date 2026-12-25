/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.builtins;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.jline.reader.History;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.impl.LineReaderImpl;
import org.jline.reader.impl.history.DefaultHistory;
import org.jline.terminal.Size;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.terminal.impl.DumbTerminal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CommandsTest {
    @Test
    void testHistoryForFileWithMoreHistoryRecordsThanAtHistoryFileSize() {
        try {
            final ByteArrayOutputStream os = new ByteArrayOutputStream();
            final File tmpHistoryFile =
                    Files.createTempFile("tmpHistory", "temp").toFile();
            tmpHistoryFile.deleteOnExit();
            try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmpHistoryFile)))) {
                bw.write("1536743099591:SELECT \\n CURRENT_TIMESTAMP \\n as \\n c1;\n"
                        + "1536743104551:SELECT \\n 'asd' as \"sdf\", 4 \\n \\n as \\n c2;\\n\n"
                        + "1536743104551:SELECT \\n 'asd' \\n as \\n c2;\\n\n"
                        + "1536743104551:!/ 2\n"
                        + "1536743104551:SELECT \\n 2123 \\n as \\n c2 from dual;\\n\n"
                        + "1536743107526:!history\n"
                        + "1536743115431:SELECT \\n 2 \\n as \\n c2;\n"
                        + "1536743115431:SELECT \\n '213' \\n as \\n c1;\n"
                        + "1536743115431:!/ 8\n");
                bw.flush();
            }
            try (Terminal terminal =
                    TerminalBuilder.builder().streams(System.in, System.out).build()) {
                terminal.setSize(Size.of(50, 30));
                final History historyFromFile = new DefaultHistory();
                final LineReaderBuilder lineReaderBuilder = LineReaderBuilder.builder()
                        .terminal(terminal)
                        .variable(LineReader.HISTORY_FILE, tmpHistoryFile.getAbsolutePath())
                        .history(historyFromFile);
                final LineReader lineReader = lineReaderBuilder.build();
                historyFromFile.attach(lineReader);
                final int maxLines = 3;
                lineReader.setVariable(LineReader.HISTORY_FILE_SIZE, maxLines);
                lineReader.getHistory().save();
                PrintStream out = new PrintStream(os, false);
                Commands.history(lineReader, out, out, Path.of(""), new String[] {"-d"});
                assertEquals(
                        maxLines + 1, os.toString(StandardCharsets.UTF_8).split("\\s+\\d{2}:\\d{2}:\\d{2}\\s+").length);
            }
        } catch (Exception e) {
            throw new RuntimeException("Test failed", e);
        }
    }

    @Test
    void highlighterViewRejectsThemePathTraversal(@TempDir Path tmp) throws Exception {
        Path configDir = Files.createDirectory(tmp.resolve("config"));
        Files.write(configDir.resolve("jnanorc"), List.of("theme dark.nanorctheme"));
        Files.write(configDir.resolve("dark.nanorctheme"), List.of("DEFAULT white"));
        // sits one level above the theme directory; the viewer must not reach it
        Files.write(tmp.resolve("outside.nanorctheme"), List.of("SECRET_TOKEN white"));

        for (String name : new String[] {"../outside.nanorctheme", "..\\outside.nanorctheme"}) {
            ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
            ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
            ByteArrayOutputStream termBytes = new ByteArrayOutputStream();
            try (Terminal terminal = TerminalBuilder.builder()
                    .dumb(true)
                    .streams(new ByteArrayInputStream(new byte[0]), termBytes)
                    .build()) {
                LineReader reader =
                        LineReaderBuilder.builder().terminal(terminal).build();
                ConfigurationPath configPath = new ConfigurationPath(configDir, configDir);
                Commands.highlighter(
                        reader,
                        terminal,
                        new PrintStream(outBytes),
                        new PrintStream(errBytes),
                        new String[] {"--view", name},
                        configPath);
            }
            String out = outBytes.toString(StandardCharsets.UTF_8);
            String err = errBytes.toString(StandardCharsets.UTF_8);
            String term = termBytes.toString(StandardCharsets.UTF_8);
            assertTrue(err.contains("Invalid theme name"), name + " should be rejected, err=" + err);
            assertFalse(out.contains("outside"), name + " must not be resolved, out=" + out);
            assertFalse(term.contains("SECRET_TOKEN"), "content outside the theme dir must not leak");
        }
    }

    @Test
    void highlighterViewReadsThemeInConfigDir(@TempDir Path tmp) throws Exception {
        Path configDir = Files.createDirectory(tmp.resolve("config"));
        Files.write(configDir.resolve("jnanorc"), List.of("theme dark.nanorctheme"));
        Files.write(configDir.resolve("dark.nanorctheme"), List.of("DEFAULT white"));

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        try (Terminal terminal = TerminalBuilder.builder()
                .dumb(true)
                .streams(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream())
                .build()) {
            LineReader reader = LineReaderBuilder.builder().terminal(terminal).build();
            ConfigurationPath configPath = new ConfigurationPath(configDir, configDir);
            Commands.highlighter(
                    reader,
                    terminal,
                    new PrintStream(outBytes),
                    new PrintStream(errBytes),
                    new String[] {"--view", "dark.nanorctheme"},
                    configPath);
        }
        String out = outBytes.toString(StandardCharsets.UTF_8);
        String err = errBytes.toString(StandardCharsets.UTF_8);
        assertFalse(err.contains("Invalid theme name"), "valid theme name must be accepted, err=" + err);
        assertTrue(out.contains("dark.nanorctheme"), "theme path should be printed, out=" + out);
    }

    @Test
    void historyEditTempFileIsOwnerOnly() throws Exception {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));

        Terminal terminal = new DumbTerminal(
                "dumb",
                "dumb",
                new ByteArrayInputStream(new byte[0]),
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8);
        AtomicReference<Set<PosixFilePermission>> seen = new AtomicReference<>();
        AtomicReference<String> content = new AtomicReference<>();
        LineReaderImpl reader = new LineReaderImpl(terminal) {
            @Override
            public void editAndAddInBuffer(Path file) throws Exception {
                seen.set(Files.getPosixFilePermissions(file));
                content.set(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            }
        };
        reader.getHistory().add("mysql -u root -psecret");
        reader.getHistory().add("history -e");

        PrintStream out = new PrintStream(new ByteArrayOutputStream(), false);
        Commands.history(reader, out, out, Path.of(""), new String[] {"-e"});

        assertEquals("mysql -u root -psecret\n", content.get());
        assertEquals(EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), seen.get());
    }

    @Test
    void historySubstitutionTreatsOldAndNewAsLiteralText() throws Exception {
        Terminal terminal = new DumbTerminal(
                "dumb",
                "dumb",
                new ByteArrayInputStream(new byte[0]),
                new ByteArrayOutputStream(),
                StandardCharsets.UTF_8);
        List<String> buffered = new ArrayList<>();
        LineReaderImpl reader = new LineReaderImpl(terminal) {
            @Override
            public void addCommandsInBuffer(Collection<String> commands) {
                buffered.addAll(commands);
            }
        };
        reader.getHistory().add("echo price=5 (a.b)");
        reader.getHistory().add("history -s");

        PrintStream out = new PrintStream(new ByteArrayOutputStream(), false);
        Commands.history(reader, out, out, Path.of(""), new String[] {"-s", "price=$5"});
        assertEquals(List.of("echo $5=5 (a.b)"), buffered);

        buffered.clear();
        reader.getHistory().add("history -s");
        Commands.history(reader, out, out, Path.of(""), new String[] {"-s", "(a.b)=x"});
        assertEquals(List.of("echo price=5 x"), buffered);
    }
}
