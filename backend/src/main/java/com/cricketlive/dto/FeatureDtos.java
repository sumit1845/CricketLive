package com.cricketlive.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public class FeatureDtos {

    public record PredictionRequest(
        @Min(value = 1, message = "innings must be 1 or 2")
        @Max(value = 2, message = "innings must be 1 or 2")
        Integer innings,

        @Min(value = 1, message = "over must be at least 1")
        Integer over,

        @NotBlank(message = "bucket is required (0-5, 6-10, or 11+)")
        String bucket
    ) {}

    public record PredictionDto(
        Long id,
        Long matchId,
        Long userId,
        String userName,
        int innings,
        int over,
        String bucket,
        Integer actualRuns,
        String actualBucket,
        Integer pointsAwarded,
        String status,
        Instant createdAt
    ) {}

    public record LeaderboardEntry(
        int rank,
        Long userId,
        String name,
        int totalPoints,
        int exactHits,
        int adjacentHits,
        int totalPredictions
    ) {}

    public record ChatRequest(
        @NotBlank(message = "Message text is required")
        @Size(max = 400, message = "Message must be 400 characters or fewer")
        String text
    ) {}

    public record ChatMessageDto(
        Long id,
        String type,
        Long matchId,
        Long userId,
        String userName,
        String userRole,
        String text,
        Instant createdAt
    ) {}

    public record AskRequest(
        @NotBlank(message = "Question is required")
        @Size(max = 300, message = "Question must be 300 characters or fewer")
        String question
    ) {}

    public record AskResponse(
        String answer,
        boolean grounded,
        String intent,
        List<String> sources
    ) {}

    public record ErrorResponse(
        String error,
        String reason,
        int status,
        List<String> details,
        Instant timestamp
    ) {
        public static ErrorResponse of(int status, String error, String reason) {
            return new ErrorResponse(error, reason, status, List.of(), Instant.now());
        }
        public static ErrorResponse of(int status, String error, String reason, List<String> details) {
            return new ErrorResponse(error, reason, status, details, Instant.now());
        }
    }
}
