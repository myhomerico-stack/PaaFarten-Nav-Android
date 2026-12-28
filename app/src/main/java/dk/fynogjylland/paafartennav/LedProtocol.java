package dk.fynogjylland.paafartennav;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32;

/** The verified 64x20 iPixel temporary-image command, not a stored program. */
public final class LedProtocol {
    private LedProtocol() {}

    public static byte[] imagePacket(byte[] png) {
        if (png.length < 33 || png.length > 4081) throw new IllegalArgumentException("Ugyldig PNG-størrelse");
        ByteBuffer p = ByteBuffer.wrap(png);
        if (p.getInt(0) != 0x89504e47 || p.getInt(4) != 0x0d0a1a0a
                || p.getInt(16) != 64 || p.getInt(20) != 20)
            throw new IllegalArgumentException("Displayet kræver PNG 64 × 20");
        CRC32 crc = new CRC32();
        crc.update(png);
        ByteBuffer out = ByteBuffer.allocate(15 + png.length).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) out.capacity()).putShort((short) 2).put((byte) 0);
        out.putInt(png.length).putInt((int) crc.getValue()).putShort((short) 0).put(png);
        return out.array();
    }
}
