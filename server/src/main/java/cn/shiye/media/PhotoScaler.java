package cn.shiye.media;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.exif.ExifIFD0Directory;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class PhotoScaler {
    static final int MAX_BYTES=32*1024*1024;
    private static final int EDGE=640;

    private PhotoScaler() {}

    // 输出仅包含像素，不复制定位、设备等 EXIF 字段。
    static byte[] jpeg(byte[] bytes) throws IOException {
        try (var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers=ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("无图片解码器");
            var reader=readers.next();
            try {
                reader.setInput(input);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if (w<1 || h<1 || Math.max(w,h)>16384 || (long)w*h>48_000_000)
                    throw new IOException("图片尺寸超限");
                var params=reader.getDefaultReadParam();
                int factor=Math.max(1,Math.max(w,h)/EDGE);
                params.setSourceSubsampling(factor,factor,0,0);
                var photo=reader.read(0,params);
                return scale(photo,orientation(bytes));
            } finally {
                reader.dispose();
            }
        }
    }

    private static int orientation(byte[] bytes) {
        try {
            var meta=ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes));
            var dir=meta.getFirstDirectoryOfType(ExifIFD0Directory.class);
            if (dir!=null) return dir.getInt(ExifIFD0Directory.TAG_ORIENTATION);
        } catch (Exception ignored) {
            // 无 EXIF 或元数据损坏时按像素原方向展示。
        }
        return 1;
    }

    private static byte[] scale(BufferedImage source,int orientation) throws IOException {
        double ratio=Math.min(1.0,(double)EDGE/Math.max(source.getWidth(),source.getHeight()));
        int w=Math.max(1,(int)Math.round(source.getWidth()*ratio));
        int h=Math.max(1,(int)Math.round(source.getHeight()*ratio));
        boolean swap=orientation>=5 && orientation<=8;
        var target=new BufferedImage(swap?h:w,swap?w:h,BufferedImage.TYPE_INT_RGB);
        var g=target.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0,0,target.getWidth(),target.getHeight());
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            switch (orientation) {
                case 2 -> {g.translate(w,0);g.scale(-1,1);}
                case 3 -> {g.translate(w,h);g.rotate(Math.PI);}
                case 4 -> {g.translate(0,h);g.scale(1,-1);}
                case 5 -> {g.rotate(Math.PI/2);g.scale(1,-1);}
                case 6 -> {g.translate(h,0);g.rotate(Math.PI/2);}
                case 7 -> {g.translate(h,w);g.rotate(Math.PI/2);g.scale(-1,1);}
                case 8 -> {g.translate(0,w);g.rotate(-Math.PI/2);}
            }
            g.drawImage(source,0,0,w,h,null);
        } finally {
            g.dispose();
            source.flush();
        }
        var out=new ByteArrayOutputStream();
        if (!ImageIO.write(target,"jpeg",out)) throw new IOException("无法生成 JPEG");
        return out.toByteArray();
    }
}
