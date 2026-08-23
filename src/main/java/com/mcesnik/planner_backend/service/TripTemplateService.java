package com.mcesnik.planner_backend.service;

import com.mcesnik.planner_backend.DTO.ApplyTripTemplateDTO;
import com.mcesnik.planner_backend.event.TripEventRecorded;
import com.mcesnik.planner_backend.exception.ImageStorageException;
import com.mcesnik.planner_backend.exception.ResourceNotFoundException;
import com.mcesnik.planner_backend.exception.TripConflictException;
import com.mcesnik.planner_backend.mapper.TemplateActivityMapper;
import com.mcesnik.planner_backend.mapper.TemplateDayMapper;
import com.mcesnik.planner_backend.mapper.TripMapper;
import com.mcesnik.planner_backend.mapper.TripStyleMapper;
import com.mcesnik.planner_backend.mapper.TripTemplateMapper;
import com.mcesnik.planner_backend.model.Activity;
import com.mcesnik.planner_backend.model.Enums.Interest;
import com.mcesnik.planner_backend.model.Enums.TripEventEntityType;
import com.mcesnik.planner_backend.model.Enums.TripEventType;
import com.mcesnik.planner_backend.model.Enums.TripRole;
import com.mcesnik.planner_backend.model.TemplateActivity;
import com.mcesnik.planner_backend.model.TemplateDay;
import com.mcesnik.planner_backend.model.Trip;
import com.mcesnik.planner_backend.model.TripDay;
import com.mcesnik.planner_backend.model.TripStyle;
import com.mcesnik.planner_backend.model.TripTemplate;
import com.mcesnik.planner_backend.model.User;
import com.mcesnik.planner_backend.model.UserTrip;
import com.mcesnik.planner_backend.repository.TripRepository;
import com.mcesnik.planner_backend.repository.TripStyleRepository;
import com.mcesnik.planner_backend.repository.TripTemplateRepository;
import com.mcesnik.planner_backend.repository.UserTripRepository;
import com.mcesnik.planner_backend.responses.FeaturedTemplateResponse;
import com.mcesnik.planner_backend.responses.TemplateActivityResponse;
import com.mcesnik.planner_backend.responses.TemplateDayResponse;
import com.mcesnik.planner_backend.responses.TripResponse;
import com.mcesnik.planner_backend.responses.TripStyleDetailResponse;
import com.mcesnik.planner_backend.responses.TripStyleResponse;
import com.mcesnik.planner_backend.responses.TripTemplateDetailResponse;
import com.mcesnik.planner_backend.responses.TripTemplateSummaryResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class TripTemplateService {

    private final TripStyleRepository styleRepository;
    private final TripTemplateRepository templateRepository;
    private final TripRepository tripRepository;
    private final UserTripRepository userTripRepository;
    private final TripStyleMapper styleMapper;
    private final TripTemplateMapper templateMapper;
    private final TemplateDayMapper dayMapper;
    private final TemplateActivityMapper activityMapper;
    private final TripMapper tripMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final SupabaseStorageService storageService;

    private static final int RECOMMENDED_LIMIT = 6;

    @Transactional(readOnly = true)
    public List<TripStyleResponse> listStyles() {
        return styleRepository.findAllByOrderByDisplayOrderAsc().stream()
                .map(styleMapper::toSummary)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<FeaturedTemplateResponse> listTemplates() {
        return templateRepository.findAllOrderedWithStyle().stream()
                .map(templateMapper::toFeatured)
                .toList();
    }

    @Transactional(readOnly = true)
    public TripStyleDetailResponse getStyle(String slug) {
        TripStyle style = styleRepository.findBySlug(slug)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Trip style not found: " + slug));

        List<TripTemplateSummaryResponse> templateSummaries = style.getTemplates().stream()
                .map(templateMapper::toSummary)
                .toList();

        return styleMapper.toDetail(style, templateSummaries);
    }

    @Transactional(readOnly = true)
    public TripTemplateDetailResponse getTemplate(String styleSlug, String templateSlug) {
        TripStyle style = styleRepository.findBySlug(styleSlug)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Trip style not found: " + styleSlug));

        TripTemplate template = templateRepository.findBySlugAndStyleId(templateSlug, style.getId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Trip template '" + templateSlug + "' not found in style '" + styleSlug + "'"));

        List<TemplateDayResponse> dayResponses = template.getDays().stream()
                .map(day -> {
                    List<TemplateActivityResponse> activities = day.getActivities().stream()
                            .map(activityMapper::toResponse)
                            .toList();
                    return dayMapper.toResponse(day, activities);
                })
                .toList();

        return templateMapper.toDetail(template, dayResponses);
    }

    @Transactional(readOnly = true)
    public List<FeaturedTemplateResponse> recommendTemplates(User user) {
        Set<Interest> userInterests = user.getPreferredInterests();
        return templateRepository.findAllOrderedWithStyle().stream()
                .filter(t -> overlap(userInterests, t.getInterests()) > 0)
                .sorted(Comparator.comparingInt(
                        (TripTemplate t) -> overlap(userInterests, t.getInterests())).reversed())
                .limit(RECOMMENDED_LIMIT)
                .map(templateMapper::toFeatured)
                .toList();
    }

    @Transactional
    public TripResponse applyTemplate(String styleSlug, String templateSlug,
                                      ApplyTripTemplateDTO dto, User currentUser) {
        TripStyle style = styleRepository.findBySlug(styleSlug)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Trip style not found: " + styleSlug));

        TripTemplate template = templateRepository.findBySlugAndStyleId(templateSlug, style.getId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Trip template '" + templateSlug + "' not found in style '" + styleSlug + "'"));

        LocalDate startDate = dto.getStartDate();
        LocalDate endDate = startDate.plusDays(template.getDurationDays() - 1);

        if (tripRepository.existsOverlappingTripForUser(currentUser.getId(), startDate, endDate)) {
            throw new TripConflictException(
                    TripConflictException.Code.OVERLAPPING_DATES,
                    "You already have a trip during these dates");
        }

        Trip trip = Trip.builder()
                .name(dto.getName() != null ? dto.getName() : template.getName())
                .description(template.getDescription())
                .destination(template.getDestination())
                .latitude(template.getLatitude())
                .longitude(template.getLongitude())
                .startDate(startDate)
                .endDate(endDate)
                .budget(dto.getBudget() != null ? dto.getBudget() : template.getEstimatedBudget())
                .interests(template.getInterests() == null
                        ? new HashSet<>()
                        : new HashSet<>(template.getInterests()))
                .build();

        List<TripDay> newDays = new ArrayList<>();
        for (TemplateDay sourceDay : template.getDays()) {
            TripDay newDay = TripDay.builder()
                    .dayNumber(sourceDay.getDayNumber())
                    .date(startDate.plusDays(sourceDay.getDayNumber() - 1))
                    .title(sourceDay.getTitle())
                    .notes(sourceDay.getNotes())
                    .trip(trip)
                    .build();

            List<Activity> dayActivities = new ArrayList<>();
            for (TemplateActivity sourceAct : sourceDay.getActivities()) {
                dayActivities.add(Activity.builder()
                        .name(sourceAct.getName())
                        .description(sourceAct.getDescription())
                        .location(sourceAct.getLocation())
                        .latitude(sourceAct.getLatitude())
                        .longitude(sourceAct.getLongitude())
                        .startTime(sourceAct.getStartTime())
                        .endTime(sourceAct.getEndTime())
                        .category(sourceAct.getCategory())
                        .cost(sourceAct.getCost())
                        .tripDay(newDay)
                        .build());
            }
            newDay.setActivities(dayActivities);
            newDays.add(newDay);
        }
        trip.setDays(newDays);

        trip = tripRepository.save(trip);
        trip.setImageUrl(copyTemplateImage(template.getImageUrl(), trip.getId()));

        UserTrip ownership = UserTrip.builder()
                .user(currentUser)
                .trip(trip)
                .role(TripRole.OWNER)
                .build();
        userTripRepository.save(ownership);

        eventPublisher.publishEvent(new TripEventRecorded(
                trip, currentUser,
                TripEventType.TRIP_CREATED, TripEventEntityType.TRIP,
                trip.getId(), trip.getName(), null));

        return tripMapper.toResponse(trip);
    }

    private String copyTemplateImage(String templateImageUrl, Long tripId) {
        if (templateImageUrl == null) {
            return null;
        }
        Optional<String> sourceKey = storageService.extractTemplateObjectPath(templateImageUrl);
        if (sourceKey.isEmpty()) {
            // external URL — safe to share, cleanup only ever deletes objects in the trip bucket
            return templateImageUrl;
        }
        String ext = sourceKey.get().substring(sourceKey.get().lastIndexOf('.') + 1);
        String destKey = "trips/" + tripId + "/" + UUID.randomUUID() + "." + ext;
        try {
            storageService.copyFromTemplateBucket(sourceKey.get(), destKey);
            return storageService.publicUrl(destKey);
        } catch (ImageStorageException e) {
            log.warn("Failed to copy template image for trip {}, trip left without image", tripId);
            return null;
        }
    }

    private int overlap(Set<Interest> userInterests, Set<Interest> templateInterests) {
        if (userInterests == null || templateInterests == null) {
            return 0;
        }
        int count = 0;
        for (Interest interest : templateInterests) {
            if (userInterests.contains(interest)) {
                count++;
            }
        }
        return count;
    }

}
