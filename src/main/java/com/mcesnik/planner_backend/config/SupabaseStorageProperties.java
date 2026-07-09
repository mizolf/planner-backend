package com.mcesnik.planner_backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "supabase.storage")
public record SupabaseStorageProperties(String url, String serviceKey, String bucket, String templateBucket) {

}
