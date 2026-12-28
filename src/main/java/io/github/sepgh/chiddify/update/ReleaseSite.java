package io.github.sepgh.chiddify.update;

import io.github.sepgh.chiddify.Failure;
import io.github.sepgh.chiddify.store.SafeFiles;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;

/** The releases page: finds, checks and downloads releases. */
public final class ReleaseSite {
    private static final int LARGEST_TEXT = 256 * 1024;
    /** A text must be here after this many times the patience, however steadily it trickles in. */
    private static final int TEXT_PATIENCE = 2;

    private final String url;
    private final List<String> keys;
    private final InetSocketAddress via;
    private final Duration patience;
    private final PackageKind kind;

    /** @param via an HTTP proxy, or null to connect directly */
    public ReleaseSite(String url, List<String> keys, InetSocketAddress via) {
        this(url, keys, via, Duration.ofSeconds(30), PackageKind.here());
    }

    /** @param patience how long the site may send nothing */
    ReleaseSite(String url, List<String> keys, InetSocketAddress via, Duration patience, PackageKind kind) {
        this.url = url;
        this.keys = keys;
        this.via = via;
        this.patience = patience;
        this.kind = kind;
    }

    /** The newest published release, or empty when there is none with a signature. */
    public Optional<Release> newest() {
        return release("/latest/download/");
    }

    public Optional<Release> version(String version) {
        return release("/download/v" + version + "/").filter(r -> r.version().equals(version));
    }

    private Optional<Release> release(String place) {
        try (HttpClient client = client()) {
            Optional<byte[]> json = text(client, place + Release.JSON);
            Optional<byte[]> signature = json.isEmpty() ? json : text(client, place + Release.SIGNATURE);
            return signature.map(s -> Release.verified(json.get(), s, keys, kind));
        }
    }

    /** Downloads the package into a directory, unless the right one is there already. */
    public Path download(Release release, Path directory, LongConsumer progress) {
        Path file = directory.resolve(release.packageName());
        Path partial = null;
        try {
            if (Files.isRegularFile(file) && Files.size(file) == release.size()) {
                try (InputStream in = Files.newInputStream(file)) {
                    if (Checksum.copy(in, OutputStream.nullOutputStream(), release.size()).equals(release.sha256())) {
                        return file;
                    }
                }
            }
            partial = SafeFiles.temporary(directory, "");
            String sum;
            try (HttpClient client = client(); OutputStream out = Files.newOutputStream(partial)) {
                String[] result = new String[1];
                boolean found = get(client, "/download/v" + release.version() + "/" + release.packageName(),
                        in -> result[0] = Checksum.copy(in, out, release.size()), progress,
                        Long.MAX_VALUE);
                if (!found) {
                    throw new Failure("the release has no package");
                }
                sum = result[0];
            }
            if (!release.sha256().equals(sum)) {
                throw new Failure("the downloaded package is not the one that was signed, so it is not used");
            }
            Files.move(partial, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return file;
        } catch (IOException e) {
            throw new Failure("cannot download the package: " + reason(e));
        } finally {
            SafeFiles.delete(partial);
        }
    }

    private HttpClient client() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .proxy(via == null ? HttpClient.Builder.NO_PROXY : ProxySelector.of(via)).build();
    }

    private Optional<byte[]> text(HttpClient client, String place) {
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        try {
            boolean found = get(client, place, in -> {
                text.write(in.readNBytes(LARGEST_TEXT + 1));
                if (text.size() > LARGEST_TEXT) {
                    throw new IOException("the answer is too large");
                }
            }, n -> { }, TEXT_PATIENCE);
            return found ? Optional.of(text.toByteArray()) : Optional.empty();
        } catch (IOException e) {
            throw new Failure("cannot look for a new version: " + reason(e));
        }
    }

    private interface Reader {
        void read(InputStream in) throws IOException;
    }

    /** @return false when the site does not have this file */
    private boolean get(HttpClient client, String place, Reader reader, LongConsumer progress, long rounds)
            throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url + place)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", "chiddify").build();
        HttpResponse<InputStream> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        try (InputStream body = response.body()) {
            if (response.statusCode() == 404) {
                return false;
            }
            if (response.statusCode() != 200) {
                throw new IOException("the site answered with error " + response.statusCode());
            }
            Watched watched = new Watched(body, progress);
            Thread clock = Thread.ofVirtual().start(() -> watched.closeWhenSlow(patience, rounds));
            try {
                reader.read(watched);
            } catch (IOException e) {
                throw watched.silent ? new IOException("the site stopped answering") : watched.broken ? new IOException() : e;
            } finally {
                clock.interrupt();
            }
            if (watched.silent) {
                throw new IOException("the site stopped answering");
            }
            return true;
        }
    }

    private static final class Watched extends java.io.FilterInputStream {
        private final LongConsumer progress;
        private final AtomicLong received = new AtomicLong();
        private volatile boolean silent;
        private boolean broken;

        Watched(InputStream in, LongConsumer progress) {
            super(in);
            this.progress = progress;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] to, int from, int length) throws IOException {
            int n;
            try {
                n = in.read(to, from, length);
            } catch (IOException e) {
                broken = true;
                throw e;
            }
            if (n > 0) {
                progress.accept(received.addAndGet(n));
            }
            return n;
        }

        void closeWhenSlow(Duration patience, long rounds) {
            try {
                long before = -1;
                for (long i = 0; i < rounds && received.get() != before; i++) {
                    before = received.get();
                    Thread.sleep(patience);
                }
                silent = true;
                in.close();
            } catch (InterruptedException | IOException e) {
                // Everything arrived, or reading fails by itself.
            }
        }
    }

    private String reason(IOException e) {
        String way = via == null ? "" : " through the connection";
        return switch (e) {
            case java.net.http.HttpTimeoutException t -> "the site did not answer in time" + way;
            case java.net.ConnectException c -> "cannot reach the site" + way;
            case javax.net.ssl.SSLException s -> "the site's certificate or encryption is not valid";
            default -> e.getMessage() == null ? "the transfer broke off" + way : e.getMessage();
        };
    }
}
