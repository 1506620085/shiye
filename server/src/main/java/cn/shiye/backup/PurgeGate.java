package cn.shiye.backup;

import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Component;

/** 单实例内，归档取快照至最后一个原件落盘期间，回收站任务不得物理删除文件。 */
@Component
public final class PurgeGate {
    private final Semaphore permit=new Semaphore(1,true);
    public boolean acquire() { return permit.tryAcquire(); }
    void await() throws InterruptedException { permit.acquire(); }
    public void release() { permit.release(); }
}
