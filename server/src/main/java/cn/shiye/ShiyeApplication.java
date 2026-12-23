package cn.shiye;

import java.time.Clock;
import cn.shiye.backup.RecoveryCli;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ShiyeApplication {
    public static void main(String[] args) {
        if (args.length>0 && "--shiye-recovery".equals(args[0])) {
            System.exit(RecoveryCli.run(args));
            return;
        }
        SpringApplication.run(ShiyeApplication.class, args);
    }

    @Bean
    Clock clock(@Value("${shiye.zone}") String zone) {
        return Clock.system(ZoneId.of(zone));
    }
}
