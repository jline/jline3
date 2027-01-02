/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.builtins;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jline.reader.impl.ReaderUtils;

/**
 * Manages configuration file paths for JLine applications.
 * <p>
 * This class provides a way to manage application and user configuration directories
 * and locate configuration files within them. It follows the common pattern of looking
 * for configuration files first in the user's configuration directory, then falling back
 * to the application's configuration directory.
 * </p>
 * <p>
 * This class also supports loading configuration files from the classpath. The application
 * configuration directory can be a classpath resource path, which will be resolved using
 * the ClasspathResourceUtil class.
 * </p>
 */
public class ConfigurationPath {
    private final Path appConfig;
    private final Path userConfig;

    /**
     * Configuration class constructor.
     * @param appConfig   Application configuration directory
     * @param userConfig  User private configuration directory
     */
    public ConfigurationPath(Path appConfig, Path userConfig) {
        this.appConfig = appConfig;
        this.userConfig = userConfig;
    }

    /**
     * Configuration class constructor with classpath resource support.
     * @param classpathResource  Classpath resource path (e.g., "/nano")
     * @param userConfig        User private configuration directory
     */
    public ConfigurationPath(String classpathResource, Path userConfig) {
        this.appConfig = null;
        this.userConfig = userConfig;
    }

    /**
     * Search configuration file first from userConfig, then appConfig directory, and finally from classpath.
     * Returns null if file is not found.
     *
     * @param  name    Configuration file name.
     * @return         Configuration file.
     */
    public Path getConfig(String name) {
        Path out = null;
        Path userPath = confine(userConfig, name);
        Path appPath = confine(appConfig, name);
        // First check user config
        if (userPath != null && Files.exists(userPath)) {
            out = userPath;
        }
        // Then check app config directory
        else if (appPath != null && Files.exists(appPath)) {
            out = appPath;
        }
        return out;
    }

    /**
     * Search configuration file from userConfig directory. Returns null if file is not found.
     * @param  name    Configuration file name.
     * @return         Configuration file.
     * @throws         IOException   When we do not have read access to the file or directory.
     *
     */
    public Path getUserConfig(String name) throws IOException {
        return getUserConfig(name, false);
    }

    /**
     * Search configuration file from userConfig directory. Returns null if file is not found.
     * @param  name    Configuration file name
     * @param  create  When true configuration file is created if not found. On POSIX file systems
     *                 it is created readable and writable by its owner only.
     * @return         Configuration file.
     * @throws         IOException   When we do not have read/write access to the file or directory.
     */
    public Path getUserConfig(String name, boolean create) throws IOException {
        Path out = null;
        Path path = confine(userConfig, name);
        if (path != null) {
            if (create) {
                ReaderUtils.createOwnerOnlyFile(path);
            }
            if (Files.exists(path)) {
                out = path;
            }
        }
        return out;
    }

    /**
     * Resolves {@code name} against {@code base} and keeps the result inside {@code base}.
     * Returns {@code null} when {@code base} is {@code null}, when the base directory cannot
     * be resolved, or when the resolved path would escape {@code base} through an absolute
     * path, {@code ..} segments, or symlink indirection.
     */
    private static Path confine(Path base, String name) {
        if (base == null) {
            return null;
        }
        try {
            Path realBase = base.toRealPath();
            Path resolved = realBase.resolve(name).normalize();
            if (!resolved.startsWith(realBase)) {
                return null;
            }
            // If the target already exists, verify its real path is also inside the base
            // to catch symlinks that point outside the config directory.
            if (Files.exists(resolved) && !resolved.toRealPath().startsWith(realBase)) {
                return null;
            }
            return resolved;
        } catch (IOException e) {
            // Base directory doesn't exist or can't be resolved
            return null;
        }
    }

    /**
     * Creates a ConfigurationPath from a classpath resource.
     *
     * @param classpathResource The classpath resource path (e.g., "/nano")
     * @return A ConfigurationPath that will look for resources in the specified classpath location
     */
    public static ConfigurationPath fromClasspath(String classpathResource) {
        return new ConfigurationPath(classpathResource, null);
    }
}
