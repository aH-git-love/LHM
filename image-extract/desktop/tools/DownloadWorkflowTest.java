package com.fj.imgextract;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.*;

/** Public CLI download -> local package diagnosis -> exact image extraction. */
public final class DownloadWorkflowTest {
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("download-workflow-");
        byte[] image = new byte[1024 * 1024]; new Random(114).nextBytes(image);
        ByteArrayOutputStream zipBytes = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(zipBytes)) {
            z.putNextEntry(new ZipEntry("images/boot.img")); z.write(image); z.closeEntry();
            z.putNextEntry(new ZipEntry("flash_all.sh")); z.write("echo never executed\n".getBytes("UTF-8")); z.closeEntry();
        }
        byte[] data = zipBytes.toByteArray();
        ExecutorService executor = Executors.newCachedThreadPool();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger requests = new AtomicInteger();
        server.setExecutor(executor);
        server.createContext("/fastboot.zip", x -> {
            try {
                requests.incrementAndGet();
                x.getResponseHeaders().set("ETag", "\"workflow-v1\"");
                if (x.getRequestMethod().equals("HEAD")) {
                    x.getResponseHeaders().set("Content-Length", Integer.toString(data.length));
                    x.sendResponseHeaders(200, -1); return;
                }
                String range = x.getRequestHeaders().getFirst("Range");
                int start = 0, end = data.length - 1;
                if (range != null) {
                    String[] pair = range.substring(6).split("-"); start = Integer.parseInt(pair[0]); end = Integer.parseInt(pair[1]);
                    x.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + data.length);
                }
                x.sendResponseHeaders(range == null ? 200 : 206, end - start + 1);
                try (OutputStream out = x.getResponseBody()) { out.write(data, start, end - start + 1); }
            } catch (IOException ignored) { } finally { x.close(); }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/fastboot.zip";
            Path downloaded = root.resolve("firmware.zip");
            String hash = java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
            check(DownloadCli.run(new String[]{"--download", url, "--out", downloaded.toString(), "--sha256", hash, "--connections", "4"}) == 0, "download CLI failed");
            check(Arrays.equals(data, Files.readAllBytes(downloaded)), "download bytes differ");
            int before = requests.get();
            check(DownloadCli.run(new String[]{"--download", url, "--out", downloaded.toString()}) == 2, "existing target should be rejected");
            check(requests.get() == before, "existing target triggered HTTP");
            Path images = root.resolve("images-out");
            check(DesktopCli.run(new String[]{downloaded.toString(), "--package-info", "--get", "images/boot.img", "--out", images.toString()}) == 0, "package diagnosis/extract CLI failed");
            check(Arrays.equals(image, Files.readAllBytes(images.resolve("boot.img"))), "export differs");
            check(DesktopCli.run(new String[]{"--lsdir", images.toString(), "--package-info"}) == 0, "directory package CLI failed");
            check(DownloadCli.run(new String[]{"--download", url, "--out", root.resolve("bad.zip").toString(), "--connections", "0"}) == 2, "invalid connections accepted");
            System.out.println("DOWNLOADWORKFLOWTEST: download hash, no overwrite, CLI package diagnosis, boot export, source close, parameter validation passed");
        } finally {
            server.stop(0); executor.shutdownNow(); executor.awaitTermination(3, TimeUnit.SECONDS);
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }
}
