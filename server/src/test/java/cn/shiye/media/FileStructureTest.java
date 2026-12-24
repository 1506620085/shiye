package cn.shiye.media;

import cn.shiye.http.Problem;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FileStructureTest {
    private static void inspect(String name,String body,int chunk) {
        byte[] data=body.getBytes(StandardCharsets.ISO_8859_1);
        var check=new FileStructure(FileFormat.of(name),data.length);
        for(int i=0;i<data.length;i+=chunk){
            byte[] part=Arrays.copyOfRange(data,i,Math.min(i+chunk,data.length));
            check.accept(part,part.length);
        }
        check.finish();
    }

    @Test void rejectsPathsAndUnrecognizedExtensions() {
        for(String name:new String[]{"../目录.pdf","a\\b.png","a.mp4.exe"})
            assertThrows(Problem.class,()->FileFormat.of(name));
    }

    @Test void checksPdfTrailerAcrossChunks() {
        String head="%PDF-1.7\n"+" ".repeat(270000);
        inspect("说明书.PDF",head+"startxref\n42\n%%EOF\n",65533);
        assertThrows(Problem.class,()->inspect("截断.pdf",head,65533));
        assertThrows(Problem.class,()->inspect("越界.pdf",head+"startxref\n999999\n%%EOF",65533));
    }

    @Test void handlesSplitVideoBoxHeadersAndRejectsTruncation() {
        String boxes="\0\0\0\014ftypisom\0\0\0\014moovtest\0\0\0\014mdatdata";
        for(int n=1;n<=16;n++)inspect("视频.mp4",boxes,n);
        assertThrows(Problem.class,()->inspect("视频.mp4",boxes.substring(0,boxes.length()-1),5));
    }
}
