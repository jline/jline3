/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.builtins;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.jline.builtins.Nano.PatternHistory;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests for the search history shared by {@link Nano} and {@link Less}.
 */
class PatternHistoryTest {

    @Test
    void persistCreatesOwnerOnlyFile(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(Files.getFileStore(dir).supportsFileAttributeView(PosixFileAttributeView.class));
        Path file = dir.resolve("search.log");

        PatternHistory history = new PatternHistory(file);
        history.add("secret");
        history.persist();

        assertEquals(List.of("secret"), Files.readAllLines(file));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
    }

    @Test
    void persistReplacesLongerContent(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("search.log");
        // Both sessions start before the file exists, the one with less to write ends last.
        PatternHistory first = new PatternHistory(file);
        PatternHistory second = new PatternHistory(file);

        first.add("first-long-search-pattern");
        first.add("second-long-search-pattern");
        first.persist();
        second.add("x");
        second.persist();

        assertEquals(List.of("x"), Files.readAllLines(file));
    }

    @Test
    void persistWithoutPatternsKeepsFile(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("search.log");
        PatternHistory idle = new PatternHistory(file);
        PatternHistory other = new PatternHistory(file);

        other.add("pattern");
        other.persist();
        idle.persist();

        assertEquals(List.of("pattern"), Files.readAllLines(file));
    }
}
