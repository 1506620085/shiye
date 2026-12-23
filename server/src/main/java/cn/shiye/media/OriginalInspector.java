package cn.shiye.media;

import cn.shiye.http.Problem;
import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

@Service
public class OriginalInspector {
    static final int PART_SIZE=8*1024*1024;
    private final Semaphore slots=new Semaphore(2);
    private final S3Client storage;
    private final String bucket;

    public OriginalInspector(S3Client storage,@Value("${shiye.storage.bucket}") String bucket) {
        this.storage=storage;
        this.bucket=bucket;
    }

    static MessageDigest sha256() {
        try {return MessageDigest.getInstance("SHA-256");}
        catch (NoSuchAlgorithmException missing) {throw new IllegalStateException(missing);}
    }

    // 上传时同时核对已登记分片。历史文件无分片记录，仅计算整件摘要。
    String inspect(String key,String name,long size,Map<Integer,String> expected) {
        if (!slots.tryAcquire()) throw new Problem(HttpStatus.TOO_MANY_REQUESTS,"BUSY","文件处理繁忙，请稍后重试");
        try {
            var request=GetObjectRequest.builder().bucket(bucket).key(key).build();
            try (var stream=storage.getObject(request)) {
                try {
                    if (stream.response().contentLength()!=size) throw Problem.conflict("原件长度不符");
                    return inspect(stream,FileFormat.of(name),size,expected);
                } catch (IOException | RuntimeException error) {
                    stream.abort();
                    throw error;
                }
            }
        } catch (IOException interrupted) {
            throw new Problem(HttpStatus.SERVICE_UNAVAILABLE,"READ_FAILED","读取原件中断，请稍后重试");
        } finally {slots.release();}
    }

    private String inspect(InputStream stream,FileFormat format,long size,Map<Integer,String> expected) throws IOException {
        MessageDigest whole=sha256(),part=sha256();
        var structure=new FileStructure(format,size);
        byte[] buf=new byte[128*1024];
        long remaining=size;
        int number=1;
        while (remaining>0) {
            int bytes=(int)Math.min(PART_SIZE,remaining);
            for (int left=bytes;left>0;) {
                int read=stream.read(buf,0,Math.min(left,buf.length));
                if (read<0) throw new EOFException();
                whole.update(buf,0,read);
                if (!expected.isEmpty()) part.update(buf,0,read);
                structure.accept(buf,read);
                left-=read;
            }
            if (!expected.isEmpty()) {
                String actual=HexFormat.of().formatHex(part.digest());
                if (!actual.equals(expected.get(number)))
                    throw Problem.conflict("第 "+number+" 个分片与上传记录不一致，请移除文件后重新上传");
            }
            remaining-=bytes;
            number++;
        }
        if (stream.read()!=-1) throw Problem.conflict("原件长度不符");
        structure.finish();
        return HexFormat.of().formatHex(whole.digest());
    }
}
