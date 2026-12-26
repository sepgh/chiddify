package io.github.sepgh.chiddify.core;

import io.github.sepgh.chiddify.Failure;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.security.SecureRandom;
import java.util.HexFormat;

/** Where a core's API listens on this machine, and the secret that opens it. */
public record Endpoint(int port, String secret) {

    static Endpoint create() {
        byte[] secret = new byte[24];
        new SecureRandom().nextBytes(secret);
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            return new Endpoint(socket.getLocalPort(), HexFormat.of().formatHex(secret));
        } catch (IOException e) {
            throw new Failure("no free port on this machine: " + e.getMessage());
        }
    }
}
