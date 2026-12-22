/*
 * Copyright (c) the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.builtins.ssh;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;

import org.apache.sshd.client.SshClient;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SshdHostKeyProviderTest {

    @TempDir
    Path tempDir;

    /**
     * The {@code sshd} builtin must serve the host key the application configured, otherwise the
     * server presents a new identity on every start and clients cannot pin it.
     */
    @Test
    void keepsConfiguredHostKeyProvider() throws Exception {
        SshServer server = SshServer.setUpDefaultServer();
        KeyPairProvider configured = new SimpleGeneratorHostKeyProvider(tempDir.resolve("hostkey.ser"));
        server.setKeyPairProvider(configured);

        Ssh ssh = newSsh(server);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream stdout = new PrintStream(out, true);
        try {
            ssh.sshd(stdout, stdout, new String[] {"sshd", "-p", "0", "start"});
            assertSame(configured, server.getKeyPairProvider());
        } finally {
            ssh.sshd(stdout, stdout, new String[] {"sshd", "stop"});
        }
    }

    /**
     * Applications that configure nothing keep the previous behaviour and get a generated key.
     */
    @Test
    void generatesHostKeyWhenNoneConfigured() throws Exception {
        SshServer server = SshServer.setUpDefaultServer();

        Ssh ssh = newSsh(server);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream stdout = new PrintStream(out, true);
        try {
            ssh.sshd(stdout, stdout, new String[] {"sshd", "-p", "0", "start"});
            assertNotNull(server.getKeyPairProvider());
        } finally {
            ssh.sshd(stdout, stdout, new String[] {"sshd", "stop"});
        }
    }

    private static Ssh newSsh(SshServer server) {
        return new Ssh(shellParams -> {}, executeParams -> {}, () -> server, SshClient::setUpDefaultClient);
    }
}
