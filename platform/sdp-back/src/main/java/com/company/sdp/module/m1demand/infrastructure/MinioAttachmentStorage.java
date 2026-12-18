package com.company.sdp.module.m1demand.infrastructure;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MinIO（S3 兼容）附件存储：独立桶，路径风格访问，桶不存在时自动创建。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "sdp.minio.enabled", havingValue = "true", matchIfMissing = true)
public class MinioAttachmentStorage implements AttachmentStorage {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;
    private final Set<String> ensuredBuckets = ConcurrentHashMap.newKeySet();

    public MinioAttachmentStorage(@Value("${sdp.minio.endpoint}") String endpoint,
                                  @Value("${sdp.minio.access-key}") String accessKey,
                                  @Value("${sdp.minio.secret-key}") String secretKey,
                                  @Value("${sdp.minio.bucket-attachment:sdp-attachment}") String bucket) {
        StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(accessKey, secretKey));
        S3Configuration conf = S3Configuration.builder().pathStyleAccessEnabled(true).build();
        this.s3 = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .credentialsProvider(credentials)
                .region(Region.US_EAST_1)
                .serviceConfiguration(conf)
                .build();
        this.presigner = S3Presigner.builder()
                .endpointOverride(URI.create(endpoint))
                .credentialsProvider(credentials)
                .region(Region.US_EAST_1)
                .serviceConfiguration(conf)
                .build();
        this.bucket = bucket;
    }

    @Override
    public String store(String key, byte[] content, String contentType) {
        ensureBucket();
        s3.putObject(PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(contentType)
                .build(), RequestBody.fromBytes(content));
        return bucket + "/" + key;
    }

    @Override
    public byte[] read(String key) {
        String objectKey = key.startsWith(bucket + "/") ? key.substring(bucket.length() + 1) : key;
        return s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(objectKey).build())
                .asByteArray();
    }

    @Override
    public String downloadUrl(String key) {
        String objectKey = key.contains("/") && key.startsWith(bucket + "/")
                ? key.substring(bucket.length() + 1) : key;
        GetObjectPresignRequest presign = GetObjectPresignRequest.builder()
                .signatureDuration(Duration.ofMinutes(30))
                .getObjectRequest(GetObjectRequest.builder().bucket(bucket).key(objectKey).build())
                .build();
        return presigner.presignGetObject(presign).url().toString();
    }

    private synchronized void ensureBucket() {
        if (ensuredBuckets.contains(bucket)) {
            return;
        }
        try {
            s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
            log.info("MinIO 附件桶已创建：{}", bucket);
        } catch (Exception e) {
            log.debug("MinIO 附件桶已存在或创建失败：{}", bucket);
        }
        ensuredBuckets.add(bucket);
    }
}
