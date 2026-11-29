package app.nexus.library.internal;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HexFormat;
import java.util.zip.CRC32C;

/**
 * Content fingerprint used to recognise a renamed/moved file: size + CRC32C of the first and last 64 KiB.
 * Reading only 128 KiB per new file keeps first scans of large libraries on spinning disks fast; combined with the
 * exact size and a same-library restriction, accidental matches are practically impossible.
 */
final class Fingerprint {

    static final int SAMPLE = 64 * 1024;

    private Fingerprint() {
    }

    static String of(Path file, long size) throws IOException {
        CRC32C head = new CRC32C();
        CRC32C tail = new CRC32C();
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            ByteBuffer buffer = ByteBuffer.allocate(SAMPLE);
            readFully(channel, buffer, 0);
            head.update(buffer.flip());
            if (size > SAMPLE) {
                buffer.clear();
                readFully(channel, buffer, Math.max(SAMPLE, size - SAMPLE));
                tail.update(buffer.flip());
            }
        }
        HexFormat hex = HexFormat.of();
        return Long.toHexString(size) + "-" + hex.toHexDigits((int) head.getValue()) + hex.toHexDigits((int) tail.getValue());
    }

    private static void readFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer, pos);
            if (read < 0) {
                break;
            }
            pos += read;
        }
    }
}
