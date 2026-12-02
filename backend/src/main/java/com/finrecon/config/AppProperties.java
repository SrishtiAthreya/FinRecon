package com.finrecon.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** All FinRecon settings under the {@code finrecon.*} prefix (see application.yml). */
@ConfigurationProperties(prefix = "finrecon")
public record AppProperties(Jwt jwt, Storage storage, Cors cors, Ingestion ingestion) {

    public record Jwt(String secret, long ttlMinutes) {
    }

    /** type = local | s3 */
    public record Storage(String type, String localDir, String s3Bucket, String s3Region, String s3Prefix) {
    }

    public record Cors(String allowedOrigins) {
    }

    public record Ingestion(int maxRows, double autoProcessConfidence) {
    }
}
