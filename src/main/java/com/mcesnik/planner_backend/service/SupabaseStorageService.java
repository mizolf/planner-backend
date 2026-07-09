package com.mcesnik.planner_backend.service;

import com.mcesnik.planner_backend.config.SupabaseStorageProperties;
import com.mcesnik.planner_backend.exception.ImageStorageException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Optional;

@Slf4j
@Service
public class SupabaseStorageService {
    private final RestClient supabaseStorageRestClient;
    private final SupabaseStorageProperties properties;

    public SupabaseStorageService(RestClient supabaseStorageRestClient, SupabaseStorageProperties properties) {
        this.supabaseStorageRestClient = supabaseStorageRestClient;
        this.properties = properties;
    }

    public String upload(String objectPath, byte[] bytes, MediaType contentType) {
        try {
            // objectPath is concatenated, not passed as a URI template variable —
            // a template variable would encode its '/' separators as %2F
            supabaseStorageRestClient.post()
                    .uri("/storage/v1/object/" + properties.bucket() + "/" + objectPath)
                    .contentType(contentType)
                    .body(bytes)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            log.error("Failed to upload storage object {}", objectPath, e);
            throw new ImageStorageException("Failed to upload image to storage");
        }
        return publicUrl(objectPath);
    }

    public void copy(String sourceKey, String destinationKey) {
        copy(properties.bucket(), sourceKey, destinationKey);
    }

    public void copyFromTemplateBucket(String sourceKey, String destinationKey) {
        copy(properties.templateBucket(), sourceKey, destinationKey);
    }

    // destination is always the trip bucket — the template bucket is never written to
    private void copy(String sourceBucket, String sourceKey, String destinationKey) {
        try {
            supabaseStorageRestClient.post()
                    .uri("/storage/v1/object/copy")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CopyRequest(sourceBucket, sourceKey, properties.bucket(), destinationKey))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            log.error("Failed to copy storage object {}/{} to {}", sourceBucket, sourceKey, destinationKey, e);
            throw new ImageStorageException("Failed to copy image in storage");
        }
    }

    public void delete(String objectPath) {
        try {
            supabaseStorageRestClient.delete()
                    .uri("/storage/v1/object/" + properties.bucket() + "/" + objectPath)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            // best-effort cleanup: an orphaned file is acceptable, a failed request is not
            log.warn("Failed to delete storage object {}", objectPath, e);
        }
    }

    public String publicUrl(String objectPath) {
        return publicUrl(properties.bucket(), objectPath);
    }

    public String templatePublicUrl(String objectPath) {
        return publicUrl(properties.templateBucket(), objectPath);
    }

    private String publicUrl(String bucket, String objectPath) {
        return properties.url() + "/storage/v1/object/public/" + bucket + "/" + objectPath;
    }

    public Optional<String> extractObjectPath(String imageUrl) {
        return extractObjectPath(properties.bucket(), imageUrl);
    }

    public Optional<String> extractTemplateObjectPath(String imageUrl) {
        return extractObjectPath(properties.templateBucket(), imageUrl);
    }

    private Optional<String> extractObjectPath(String bucket, String imageUrl) {
        String prefix = publicUrl(bucket, "");
        if (imageUrl == null || !imageUrl.startsWith(prefix)) {
            return Optional.empty();
        }
        return Optional.of(imageUrl.substring(prefix.length()));
    }

    private record CopyRequest(String bucketId, String sourceKey, String destinationBucket, String destinationKey) {}
}
