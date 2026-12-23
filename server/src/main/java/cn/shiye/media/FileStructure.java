package cn.shiye.media;

import cn.shiye.http.Problem;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

// 流式结构检查，仅保留开头和末尾。MP4 按顶层 box 长度跳过视频载荷。
final class FileStructure {
    private final FileFormat format;
    private final long size;
    private long offset;
    private final byte[] prefix;
    private final byte[] suffix;
    private final ByteBuffer box=ByteBuffer.allocate(16);
    private long nextBox;
    private boolean movie,media;

    FileStructure(FileFormat format,long size) {
        this.format=format;
        this.size=size;
        prefix=new byte[(int)Math.min(262144,size)];
        suffix=new byte[(int)Math.min(8192,size)];
    }

    void accept(byte[] buf,int count) {
        if (offset<prefix.length)
            System.arraycopy(buf,0,prefix,(int)offset,Math.min(count,prefix.length-(int)offset));
        long tailStart=size-suffix.length;
        if (offset+count>tailStart) {
            int first=(int)Math.max(0,tailStart-offset);
            System.arraycopy(buf,first,suffix,(int)(offset+first-tailStart),count-first);
        }
        if (format==FileFormat.MP4) readBoxes(buf,count);
        offset+=count;
    }

    private void readBoxes(byte[] buf,int count) {
        while (nextBox<size && nextBox+box.position()<offset+count) {
            int start=(int)(nextBox+box.position()-offset);
            int length=box.position()<8?8:16;
            box.put(buf,start,Math.min(count-start,length-box.position()));
            if (box.position()<length) break;
            long bytes=Integer.toUnsignedLong(box.getInt(0));
            if (bytes==1 && length==8) continue;
            if (bytes==1) bytes=box.getLong(8);
            else if (bytes==0) bytes=size-nextBox;
            if (bytes<length || bytes>size-nextBox) throw invalid();
            String type=new String(box.array(),4,4,StandardCharsets.US_ASCII);
            if (bytes>length) {
                movie|=type.equals("moov");
                media|=type.equals("mdat");
            }
            nextBox+=bytes;
            box.clear();
        }
    }

    void finish() {
        format.checkHeader(prefix);
        String head=new String(prefix,StandardCharsets.ISO_8859_1);
        String tail=new String(suffix,StandardCharsets.ISO_8859_1);
        var bytes=ByteBuffer.wrap(prefix);
        boolean valid=switch (format) {
            case JPG -> size>16 && head.contains("\377\332") && tail.contains("\377\331");
            case PNG -> size>45 && head.startsWith("IHDR",12) && bytes.getInt(8)==13
                    && bytes.getInt(16)>0 && bytes.getInt(20)>0 && tail.endsWith("IEND\256B\140\202");
            case WEBP -> size>=20 && Integer.toUnsignedLong(bytes.order(ByteOrder.LITTLE_ENDIAN).getInt(4))+8==size
                    && (head.startsWith("VP8 ",12)||head.startsWith("VP8L",12)||head.startsWith("VP8X",12));
            case MP4 -> movie && media && nextBox==size;
            case WEBM -> head.toLowerCase(Locale.ROOT).contains("webm") && head.contains("\030\123\200\147");
            case PDF -> head.matches("(?s)%PDF-[12]\\.[0-9].*") && pdfEnd(tail);
        };
        if (!valid) throw invalid();
    }

    private boolean pdfEnd(String tail) {
        var match=Pattern.compile("startxref\\s+([0-9]{1,15})\\s+%%EOF[\\s\\x00]*\\z").matcher(tail);
        return match.find() && Long.parseLong(match.group(1))<size;
    }

    private Problem invalid() {
        return Problem.invalid("文件结构异常或内容不完整，请重新选择有效的 "+format.name()+" 文件");
    }
}
