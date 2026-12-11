package com.testforge.backend.support;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * A scripted child process for TestRunner tests (B-047, C-38). It never starts anything. A process that
 * is not {@code finishes} keeps running until {@link #destroyForcibly()} is called, which is how the
 * timeout path is exercised.
 */
public class FakeProcess extends Process {

    private final InputStream stdout;
    private final int exitCode;
    private final boolean finishes;
    private final List<ProcessHandle> descendants;
    private volatile boolean destroyed;

    public FakeProcess(String stdoutText, int exitCode, boolean finishes, List<ProcessHandle> descendants) {
        this.stdout = new ByteArrayInputStream(stdoutText.getBytes(StandardCharsets.UTF_8));
        this.exitCode = exitCode;
        this.finishes = finishes;
        this.descendants = List.copyOf(descendants);
    }

    public static FakeProcess finishedWith(String stdoutText, int exitCode) {
        return new FakeProcess(stdoutText, exitCode, true, List.of());
    }

    public boolean wasDestroyed() {
        return destroyed;
    }

    @Override
    public OutputStream getOutputStream() {
        return OutputStream.nullOutputStream();
    }

    @Override
    public InputStream getInputStream() {
        return stdout;
    }

    @Override
    public InputStream getErrorStream() {
        return InputStream.nullInputStream();
    }

    @Override
    public int waitFor() throws InterruptedException {
        return exitValue();
    }

    @Override
    public boolean waitFor(long timeout, TimeUnit unit) {
        return finishes || destroyed;
    }

    @Override
    public int exitValue() {
        if (!finishes && !destroyed) {
            throw new IllegalThreadStateException("still running");
        }
        return destroyed && !finishes ? 137 : exitCode;
    }

    @Override
    public boolean isAlive() {
        return !(finishes || destroyed);
    }

    @Override
    public void destroy() {
        destroyed = true;
    }

    @Override
    public Process destroyForcibly() {
        destroyed = true;
        return this;
    }

    @Override
    public Stream<ProcessHandle> descendants() {
        return descendants.stream();
    }

    @Override
    public long pid() {
        return 4242L;
    }

    public void close() throws IOException {
        stdout.close();
    }
}
