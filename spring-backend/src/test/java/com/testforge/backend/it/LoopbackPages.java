package com.testforge.backend.it;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;

/**
 * Serves the golden test pages on {@code 127.0.0.1} with an ephemeral port (C-37, quickstart §7). The live tests
 * use it as the allowlisted target, so no page leaves the machine. Only names in {@code golden/pages/} are served.
 */
final class LoopbackPages implements AutoCloseable {

    private static final Pattern NAME = Pattern.compile("[a-z0-9-]+\\.html");

    private final HttpServer server;

    private LoopbackPages(HttpServer server) {
        this.server = server;
    }

    static LoopbackPages start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String name = exchange.getRequestURI().getPath().replaceFirst("^/", "");
            ClassPathResource resource = NAME.matcher(name).matches()
                    ? new ClassPathResource("golden/pages/" + name) : null;
            if (resource == null || !resource.exists()) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            byte[] body;
            try (InputStream in = resource.getInputStream()) {
                body = in.readAllBytes();
            }
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        return new LoopbackPages(server);
    }

    /** The URL of one page, for example {@code http://127.0.0.1:53211/login.html}. */
    String url(String name) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/" + name;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
