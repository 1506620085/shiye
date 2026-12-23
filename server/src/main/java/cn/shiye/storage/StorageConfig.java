package cn.shiye.storage;

import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration
public class StorageConfig {
    @Bean(destroyMethod = "close")
    S3Client storage(
            @Value("${shiye.storage.endpoint}") URI endpoint,
            @Value("${shiye.storage.region}") String region,
            @Value("${shiye.storage.access-key}") String access,
            @Value("${shiye.storage.secret-key}") String secret) {
        return S3Client.builder().endpointOverride(endpoint).region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(access, secret)))
                .forcePathStyle(true)
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofMinutes(3)))
                .build();
    }
}
