/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.terminal.impl;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;

import org.jline.terminal.CellSize;
import org.jline.terminal.Terminal;

/**
 * Implementation of Kitty's Graphics Protocol.
 *
 * <p>The Kitty Graphics Protocol is a modern terminal graphics protocol that supports
 * advanced features like animations, transparency, and efficient image transmission.
 * It uses escape sequences of the form: {@code <ESC>_G<control data>;<payload><ESC>\}</p>
 *
 * <p>This protocol is supported by:</p>
 * <ul>
 *   <li>Kitty terminal</li>
 *   <li>WezTerm</li>
 *   <li>Ghostty (planned)</li>
 * </ul>
 *
 * <p>The protocol supports various transmission formats including base64 encoding,
 * direct file paths, and chunked transmission for large images.</p>
 *
 * @see <a href="https://sw.kovidgoyal.net/kitty/graphics-protocol.html">Kitty Graphics Protocol</a>
 * @since 3.30.0
 */
public class KittyGraphics implements TerminalGraphics {

    /**
     * Creates a new KittyGraphics instance.
     */
    public KittyGraphics() {
        // Default constructor
    }

    private static final String KITTY_GRAPHICS_START = "\033_G";
    private static final String KITTY_GRAPHICS_END = "\033\\";

    /** The most base64 data one escape sequence may carry. */
    static final int CHUNK_SIZE = 4096;

    private static final AtomicInteger imageIdCounter = new AtomicInteger(1);

    @Override
    public Protocol getProtocol() {
        return Protocol.KITTY;
    }

    @Override
    public boolean isSupported(Terminal terminal) {
        // Basic terminal types cannot support Kitty graphics
        String termType = terminal.getType();
        if (termType != null) {
            switch (termType) {
                case "dumb":
                case "vt100":
                case "vt102":
                case "ansi":
                    return false;
                default:
                    break;
            }
        }

        // Check TERM_PROGRAM environment variable
        String termProgram = terminal.getenv("TERM_PROGRAM");

        // Check if this is Ghostty first - skip runtime detection to avoid hanging
        if ("com.mitchellh.ghostty".equals(termProgram) || "ghostty".equals(termProgram)) {
            return true;
        }

        // Check for Ghostty-specific environment variables
        if (terminal.getenv("GHOSTTY_RESOURCES_DIR") != null) {
            return true;
        }

        // Check terminal type for Ghostty
        if (termType != null && termType.contains("ghostty")) {
            return true;
        }

        // Check for Kitty terminal
        if ("kitty".equals(termProgram)) {
            return true;
        }

        // Check for WezTerm
        if ("WezTerm".equals(termProgram)) {
            return true;
        }

        // Check for iTerm2 (supports Kitty graphics protocol since version 3.5.0)
        if ("iTerm.app".equals(termProgram)) {
            String termProgramVersion = terminal.getenv("TERM_PROGRAM_VERSION");
            if (termProgramVersion != null) {
                try {
                    String[] versionParts = termProgramVersion.split("\\.");
                    if (versionParts.length >= 2) {
                        int major = Integer.parseInt(versionParts[0]);
                        int minor = Integer.parseInt(versionParts[1]);
                        // iTerm2 supports Kitty graphics protocol since 3.5.0
                        if (major > 3 || (major == 3 && minor >= 5)) {
                            return true;
                        }
                    }
                } catch (NumberFormatException e) {
                    // If version parsing fails, assume it's supported for recent iTerm2
                    return true;
                }
            }
        }

        // Check TERM environment variable
        String term = terminal.getenv("TERM");
        if (term != null && term.contains("kitty")) {
            return true;
        }

        // Check for Kitty-specific capabilities
        // Kitty sets KITTY_WINDOW_ID when running
        if (terminal.getenv("KITTY_WINDOW_ID") != null) {
            return true;
        }

        return false;
    }

    @Override
    public int getPriority() {
        // Kitty protocol has high priority due to its advanced features
        return 90;
    }

    @Override
    public void displayImage(Terminal terminal, BufferedImage image) throws IOException {
        displayImage(terminal, image, new ImageOptions());
    }

    @Override
    public void displayImage(Terminal terminal, BufferedImage image, ImageOptions options) throws IOException {
        CellSize cellSize = options.getCellSize() != null ? options.getCellSize() : terminal.getCellSize();
        String kittyData = encode(image, options, cellSize, CHUNK_SIZE);
        terminal.writer().print(kittyData);
        terminal.writer().flush();
    }

    @Override
    public void displayImage(Terminal terminal, File file) throws IOException {
        displayImage(terminal, file, new ImageOptions());
    }

    @Override
    public void displayImage(Terminal terminal, File file, ImageOptions options) throws IOException {
        try (FileInputStream fis = new FileInputStream(file)) {
            displayImage(terminal, fis, options);
        }
    }

    @Override
    public void displayImage(Terminal terminal, InputStream inputStream) throws IOException {
        displayImage(terminal, inputStream, new ImageOptions());
    }

    @Override
    public void displayImage(Terminal terminal, InputStream inputStream, ImageOptions options) throws IOException {
        BufferedImage image = ImageIO.read(inputStream);
        if (image == null) {
            throw new IOException("Unable to read image from input stream");
        }
        displayImage(terminal, image, options);
    }

    @Override
    public String convertImage(BufferedImage image, ImageOptions options) throws IOException {
        return encode(image, options, options.getCellSize(), CHUNK_SIZE);
    }

    /**
     * Converts an image, splitting its data into chunks of at most the given size.
     * {@link #convertImage(BufferedImage, ImageOptions)} already splits it into chunks
     * of {@value #CHUNK_SIZE} bytes, the most the protocol allows.
     *
     * @param image the image to convert
     * @param options display options
     * @param chunkSize maximum size of each chunk, rounded down to a multiple of 4
     * @return the complete Kitty graphics protocol sequence
     * @throws IOException if an I/O error occurs
     */
    public String convertImageChunked(BufferedImage image, ImageOptions options, int chunkSize) throws IOException {
        return encode(image, options, options.getCellSize(), chunkSize);
    }

    /**
     * Encodes an image as Kitty graphics escape sequences.
     *
     * <p>The base64 data is split into chunks: every chunk but the last has
     * {@code m=1} and the last has {@code m=0}. Only the first chunk carries the
     * image's keys; later chunks carry only {@code m} and {@code q}, as the protocol
     * requires.</p>
     *
     * @param image the image to encode
     * @param options display options
     * @param cellSize the terminal's cell size, or {@code null} if unknown
     * @param chunkSize maximum size of each chunk, rounded down to a multiple of 4
     * @return the complete Kitty graphics protocol sequence
     * @throws IOException if an I/O error occurs
     */
    private String encode(BufferedImage image, ImageOptions options, CellSize cellSize, int chunkSize)
            throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "PNG", baos);
        String base64Data = Base64.getEncoder().encodeToString(baos.toByteArray());

        StringBuilder controlData = new StringBuilder();
        controlData.append("a=T"); // action: transmit and display
        controlData.append(",f=100"); // format: PNG
        controlData.append(",i=").append(imageIdCounter.getAndIncrement()); // image ID
        controlData.append(",q=2"); // quiet mode: suppress responses
        appendDisplaySize(controlData, image, options, cellSize);
        if (Boolean.FALSE.equals(options.getMoveCursor())) {
            controlData.append(",C=1"); // leave the cursor where it was
        }
        if (options.getName() != null) {
            controlData.append(",n=").append(base64Encode(options.getName()));
        }

        // Chunks of base64 must hold whole groups of 4 characters.
        int size = Math.max(4, chunkSize - chunkSize % 4);
        StringBuilder result = new StringBuilder();
        int start = 0;
        do {
            int end = Math.min(start + size, base64Data.length());
            boolean more = end < base64Data.length();
            result.append(KITTY_GRAPHICS_START);
            if (start == 0) {
                result.append(controlData).append(',');
            }
            result.append("m=").append(more ? 1 : 0);
            if (start > 0) {
                result.append(",q=2");
            }
            result.append(';');
            result.append(base64Data, start, end);
            result.append(KITTY_GRAPHICS_END);
            start = end;
        } while (start < base64Data.length());
        return result.toString();
    }

    /**
     * Appends the display size in cells: {@code c} for columns and {@code r} for rows.
     * Given only one, the terminal computes the other from the image's aspect ratio.
     * Given both while preserving the aspect ratio, only the one that limits the image
     * is sent, so it fits inside the area. That needs the cell size; without it, both
     * are sent and the image fills the area.
     */
    private static void appendDisplaySize(
            StringBuilder controlData, BufferedImage image, ImageOptions options, CellSize cellSize) {
        Integer columns = options.getWidth();
        Integer rows = options.getHeight();
        if (fitsInArea(options) && cellSize != null) {
            int areaColumns = columns;
            int areaRows = rows;
            double areaRatio = (double) (areaColumns * cellSize.getWidth()) / (areaRows * cellSize.getHeight());
            double imageRatio = (double) image.getWidth() / image.getHeight();
            if (imageRatio > areaRatio) {
                rows = null;
            } else {
                columns = null;
            }
        }
        if (columns != null) {
            controlData.append(",c=").append(columns);
        }
        if (rows != null) {
            controlData.append(",r=").append(rows);
        }
    }

    private static boolean fitsInArea(ImageOptions options) {
        return options.getWidth() != null
                && options.getHeight() != null
                && !Boolean.FALSE.equals(options.getPreserveAspectRatio());
    }

    /**
     * Deletes an image from the terminal's memory.
     *
     * @param terminal the terminal
     * @param imageId the ID of the image to delete
     * @throws IOException if an I/O error occurs
     */
    public void deleteImage(Terminal terminal, int imageId) throws IOException {
        String deleteSequence = KITTY_GRAPHICS_START + "a=d,i=" + imageId + ",q=2" + KITTY_GRAPHICS_END;
        terminal.writer().print(deleteSequence);
        terminal.writer().flush();
    }

    /**
     * Clears all images from the terminal.
     *
     * @param terminal the terminal
     * @throws IOException if an I/O error occurs
     */
    public void clearAllImages(Terminal terminal) throws IOException {
        String clearSequence = KITTY_GRAPHICS_START + "a=d,q=2" + KITTY_GRAPHICS_END;
        terminal.writer().print(clearSequence);
        terminal.writer().flush();
    }

    /**
     * Base64 encodes a string value for use in the control data.
     *
     * <p>Control data is a comma separated list of {@code key=value} pairs sitting inside the
     * {@code <ESC>_G ... <ESC>\} frame, so a value must not carry the separators or the string
     * terminator.</p>
     *
     * @param input the string to encode
     * @return the base64-encoded string
     */
    private String base64Encode(String input) {
        return Base64.getEncoder().encodeToString(input.getBytes(StandardCharsets.UTF_8));
    }
}
