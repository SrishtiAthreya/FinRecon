package com.finrecon.storage;

import com.finrecon.config.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

/**
 * Stores raw files in S3 with server-side encryption. Credentials come from the default AWS provider chain
 * (ECS task role / EC2 instance profile in AWS, env vars or ~/.aws locally) — never from config files.
 */
@Service
@ConditionalOnProperty(name = "finrecon.storage.type", havingValue = "s3")
public class S3StorageService implements StorageService {

    private final S3Client s3;
    private final String bucket;
    private final String prefix;

    public S3StorageService(AppProperties props) {
        this.s3 = S3Client.builder().region(Region.of(props.storage().s3Region())).build();
        this.bucket = props.storage().s3Bucket();
        String p = props.storage().s3Prefix();
        this.prefix = p == null || p.isBlank() ? "" : (p.endsWith("/") ? p : p + "/");
    }

    @Override
    public String put(Long orgId, String fileHash, String fileName, byte[] bytes) {
        String key = prefix + "org-" + orgId + "/" + fileHash;
        s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key)
                        .serverSideEncryption(ServerSideEncryption.AES256)
                        .metadata(java.util.Map.of("original-name", fileName == null ? "" : fileName.replaceAll("[^\\x20-\\x7E]", "_")))
                        .build(),
                RequestBody.fromBytes(bytes));
        return key;
    }

    @Override
    public byte[] get(String key) {
        return s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build()).asByteArray();
    }
}
