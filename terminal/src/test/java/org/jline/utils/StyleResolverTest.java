/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StyleResolverTest {

    private final StyleResolver resolver = new StyleResolver(key -> null);

    @Test
    void resolveValidColor() {
        assertEquals(AttributedStyle.DEFAULT.foreground(AttributedStyle.RED), resolver.resolve("fg:red"));
    }

    /**
     * A color specification with an empty color-name (e.g. {@code fg:}) must not crash.
     * Per the class contract an invalid specification resolves to {@link AttributedStyle#DEFAULT}.
     */
    @Test
    void resolveEmptyColorNameReturnsDefault() {
        assertEquals(AttributedStyle.DEFAULT, resolver.resolve("fg:"));
        assertEquals(AttributedStyle.DEFAULT, resolver.resolve("bg:"));
        assertEquals(AttributedStyle.DEFAULT, resolver.resolve("fg-rgb:"));
        assertEquals(AttributedStyle.DEFAULT, resolver.resolve("bg-rgb:"));
    }
}
