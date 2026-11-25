/*  Copyright (C) 2024-2025 Gadgetbridge contributors

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.polar.sync;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/**
 * Builds the gzipped tar a Polar watch expects at {@code /SYNCPART.TGZ?CID=<uuid>}.
 *
 * <p>Polar Flow ends a sync by pushing one of these — 78 files in the captured session, including a
 * {@code DELETE} manifest listing on-device paths to remove. The watch appears to treat that push as
 * the phone's half of the exchange.
 *
 * <p>Written by hand because the project carries no tar library, and the format needed here is
 * small: ustar headers, 512-byte blocks, two zero blocks to close.
 *
 * <p><b>Deliberately conservative.</b> {@link #minimal()} produces an archive whose {@code DELETE}
 * manifest is empty and which carries no data files, so applying it cannot remove or overwrite
 * anything on the watch. Adding entries is possible but is a separate decision.
 */
public final class PolarSyncArchive {

    public static final String DELETE_MANIFEST = "DELETE";
    private static final int BLOCK = 512;
    private static final String FILE_MODE = "0100644";
    private static final String DIR_MODE = "0040755";

    private static final byte[] DIRECTORY = null;

    private final Map<String, byte[]> entries = new LinkedHashMap<>();
    private long mtimeSeconds;

    public static PolarSyncArchive minimal() {
        final PolarSyncArchive archive = new PolarSyncArchive();
        archive.add(DELETE_MANIFEST, new byte[0]);
        return archive;
    }

    public PolarSyncArchive add(final String path, final byte[] content) {
        entries.put(path, content != null ? content : new byte[0]);
        return this;
    }

    public PolarSyncArchive addDirectory(final String path) {
        entries.put(path.endsWith("/") ? path : path + "/", DIRECTORY);
        return this;
    }

    public PolarSyncArchive mtime(final long epochSeconds) {
        this.mtimeSeconds = epochSeconds;
        return this;
    }

    public java.util.Set<String> names() {
        return entries.keySet();
    }

    public byte[] build() throws IOException {
        final ByteArrayOutputStream tar = new ByteArrayOutputStream();
        for (final Map.Entry<String, byte[]> entry : entries.entrySet()) {
            writeEntry(tar, entry.getKey(), entry.getValue());
        }
        tar.write(new byte[BLOCK * 2]);

        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(tar.toByteArray());
        }
        return out.toByteArray();
    }

    private void writeEntry(final ByteArrayOutputStream tar, final String name,
                            final byte[] content) throws IOException {
        final boolean directory = content == DIRECTORY;
        final int size = directory ? 0 : content.length;
        final byte[] header = new byte[BLOCK];
        
        if (name.getBytes(StandardCharsets.US_ASCII).length > 99) {
            throw new IOException("Path too long for a tar header: " + name);
        }
        putBytes(header, 0, name, 100);
        putField(header, 100, directory ? DIR_MODE : FILE_MODE, 8);
        putField(header, 108, "0000000", 8);
        putField(header, 116, "0000000", 8);
        putField(header, 124, octal(size, 11), 12);
        putField(header, 136, octal(mtimeSeconds, 11), 12);
        for (int i = 148; i < 156; i++) {
            header[i] = ' ';
        }
        header[156] = (byte) (directory ? '5' : '0');
        putBytes(header, 257, "ustar", 6);
        header[263] = '0';
        header[264] = '0';
        putField(header, 329, "0000000", 8);
        putField(header, 337, "0000000", 8);

        int checksum = 0;
        for (final byte b : header) {
            checksum += b & 0xFF;
        }
        putBytes(header, 148, octal(checksum, 6), 7);
        header[154] = 0;
        header[155] = ' ';

        tar.write(header);
        if (directory) {
            return;
        }
        tar.write(content);
        final int padding = (BLOCK - (content.length % BLOCK)) % BLOCK;
        if (padding > 0) {
            tar.write(new byte[padding]);
        }
    }

    private static void putField(final byte[] target, final int offset, final String value,
                                final int length) {
        putBytes(target, offset, value, length);
        target[offset + length - 1] = ' ';
    }

    private static void putBytes(final byte[] target, final int offset, final String value,
                                 final int length) {
        final byte[] raw = value.getBytes(StandardCharsets.US_ASCII);
        final int n = Math.min(raw.length, length - 1);
        System.arraycopy(raw, 0, target, offset, n);
    }

    public static byte[] deleteManifest(final java.util.List<String> paths) {
        final StringBuilder sb = new StringBuilder();
        for (final String path : paths) {
            sb.append(path).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String octal(final long value, final int digits) {
        final StringBuilder sb = new StringBuilder(Long.toOctalString(value));
        while (sb.length() < digits) {
            sb.insert(0, '0');
        }
        return sb.toString();
    }
}
