package com.mcesnik.planner_backend.service;

import com.mcesnik.planner_backend.exception.InvalidFileException;
import com.mcesnik.planner_backend.exception.ResourceNotFoundException;
import com.mcesnik.planner_backend.mapper.TripMapper;
import com.mcesnik.planner_backend.model.Trip;
import com.mcesnik.planner_backend.model.User;
import com.mcesnik.planner_backend.repository.TripRepository;
import com.mcesnik.planner_backend.responses.TripResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

@Service
public class TripImageService {
    private static final long MAX_BYTES = 5 * 1024 * 1024;
    private static final Map<String, String> ALLOWED_TYPES = Map.of(
            "image/jpeg", "jpg",
            "image/png", "png",
            "image/webp", "webp");

    private final TripRepository tripRepository;
    private final TripAuthorizationService tripAuthorizationService;
    private final SupabaseStorageService storageService;
    private final TripMapper tripMapper;

    public TripImageService(TripRepository tripRepository,
                            TripAuthorizationService tripAuthorizationService,
                            SupabaseStorageService storageService,
                            TripMapper tripMapper) {
        this.tripRepository = tripRepository;
        this.tripAuthorizationService = tripAuthorizationService;
        this.storageService = storageService;
        this.tripMapper = tripMapper;
    }

    public TripResponse uploadImage(Long tripId, MultipartFile file, User currentUser) {
        tripAuthorizationService.validateEditorOrOwner(tripId, currentUser);
        byte[] bytes = readAndValidate(file);
        String contentType = file.getContentType();

        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new ResourceNotFoundException("Trip not found"));
        String oldImageUrl = trip.getImageUrl();

        String objectPath = "trips/" + tripId + "/" + UUID.randomUUID() + "." + ALLOWED_TYPES.get(contentType);
        String imageUrl = storageService.upload(objectPath, bytes, MediaType.parseMediaType(contentType));

        trip.setImageUrl(imageUrl);
        tripRepository.save(trip);

        // cleanup last: worst case is an orphaned file, never a trip pointing at a deleted one
        storageService.extractObjectPath(oldImageUrl).ifPresent(storageService::delete);
        return tripMapper.toResponse(trip);
    }

    public TripResponse deleteImage(Long tripId, User currentUser) {
        tripAuthorizationService.validateEditorOrOwner(tripId, currentUser);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new ResourceNotFoundException("Trip not found"));
        String oldImageUrl = trip.getImageUrl();

        trip.setImageUrl(null);
        tripRepository.save(trip);

        storageService.extractObjectPath(oldImageUrl).ifPresent(storageService::delete);
        return tripMapper.toResponse(trip);
    }

    private byte[] readAndValidate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidFileException("File is required");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new InvalidFileException("File exceeds the maximum allowed size of 5MB");
        }
        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_TYPES.containsKey(contentType)) {
            throw new InvalidFileException("Only JPEG, PNG and WebP images are allowed");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new InvalidFileException("Failed to read uploaded file");
        }

        if (!magicBytesMatch(contentType, bytes)) {
            throw new InvalidFileException("File content does not match its declared type");
        }
        return bytes;
    }

    private boolean magicBytesMatch(String contentType, byte[] bytes) {
        return switch (contentType) {
            case "image/jpeg" -> matchesAt(bytes, 0, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
            case "image/png" -> matchesAt(bytes, 0, new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47});
            case "image/webp" -> matchesAt(bytes, 0, "RIFF".getBytes(StandardCharsets.US_ASCII))
                    && matchesAt(bytes, 8, "WEBP".getBytes(StandardCharsets.US_ASCII));
            default -> false;
        };
    }

    private static boolean matchesAt(byte[] bytes, int offset, byte[] expected) {
        if (bytes.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (bytes[offset + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
