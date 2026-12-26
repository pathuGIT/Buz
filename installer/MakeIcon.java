import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Makes every icon Buz needs from icon.png (a white B with a transparent background).
 * Run from the Buz folder: java installer/MakeIcon.java [buz.ico]
 */
public class MakeIcon {
    public static void main(String[] args) throws IOException {
        BufferedImage large = ImageIO.read(new File("icon.png"));
        // Outside the editor the white B sits on a black tile, so that it shows on light screens too.
        BufferedImage tile = onBlackTile(large);
        ImageIO.write(resize(large, 128), "png", new File("web/logo.png"));
        ImageIO.write(resize(tile, 64), "png", new File("web/logo-small.png"));
        if (args.length == 0) return;

        int[] sizes = {16, 24, 32, 48, 64, 128, 256};
        List<byte[]> pictures = new ArrayList<>();
        for (int size : sizes) {
            var png = new ByteArrayOutputStream();
            ImageIO.write(resize(tile, size), "png", png);
            pictures.add(png.toByteArray());
        }
        // An .ico file: a header, one entry per size, then the PNG pictures.
        int offset = 6 + 16 * sizes.length;
        var ico = ByteBuffer.allocate(offset + pictures.stream().mapToInt(p -> p.length).sum())
                .order(ByteOrder.LITTLE_ENDIAN);
        ico.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);
        for (int i = 0; i < sizes.length; i++) {
            ico.put((byte) sizes[i]).put((byte) sizes[i]).put((byte) 0).put((byte) 0); // 256 is stored as 0
            ico.putShort((short) 1).putShort((short) 32).putInt(pictures.get(i).length).putInt(offset);
            offset += pictures.get(i).length;
        }
        pictures.forEach(ico::put);
        Files.write(new File(args[0]).toPath(), ico.array());
    }

    static BufferedImage onBlackTile(BufferedImage letter) {
        int size = letter.getWidth();
        var tile = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var g = tile.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(java.awt.Color.BLACK);
        g.fillRoundRect(0, 0, size, size, size / 5, size / 5);
        g.drawImage(letter, 0, 0, null);
        g.dispose();
        return tile;
    }

    /** Shrinks in halves, which keeps small pictures sharp. */
    static BufferedImage resize(BufferedImage image, int size) {
        BufferedImage current = image;
        do {
            int next = Math.max(size, current.getWidth() / 2);
            var half = new BufferedImage(next, next, BufferedImage.TYPE_INT_ARGB);
            var g = half.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(current, 0, 0, next, next, null);
            g.dispose();
            current = half;
        } while (current.getWidth() > size);
        return current;
    }
}
