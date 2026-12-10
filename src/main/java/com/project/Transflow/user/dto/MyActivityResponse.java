package com.project.Transflow.user.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MyActivityResponse {

    private Summary summary;
    private List<CategoryStat> categoryStats;
    private List<TranslationItem> translations;
    private List<TimelineItem> timeline;
    private List<MemoItem> memos;
    private List<CommentItem> comments;
    private List<InquiryItem> inquiries;

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Summary {
        private int inTranslationCount;
        private int pendingReviewCount;
        private int completedCount;
        private int rejectedCount;
        private long totalCompletedChars;
        private int totalMemosCount;
        private int totalCommentsCount;
        private int totalInquiriesCount;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CategoryStat {
        private Long categoryId;
        private String categoryName;
        private int count;
        private int completedCount;
        private long totalChars;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TranslationItem {
        private Long documentId;
        private Long sourceDocumentId;
        private String title;
        private Long categoryId;
        private String categoryName;
        private String status;
        private Integer estimatedLength;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
        private String latestReviewStatus;
        private String reviewComment;
        private String reviewerName;
        private LocalDateTime reviewedAt;
        private String publishedUrl;
        private LocalDateTime publishedAt;
        private String publishStatus;
        private boolean hasMemo;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TimelineItem {
        private String type; // STARTED, SUBMITTED_REVIEW, APPROVED, REJECTED, PUBLISHED, MEMO, COMMENT, INQUIRY
        private String title;
        private String description;
        private Long targetId;
        private String targetType; // DOCUMENT, INQUIRY
        private LocalDateTime createdAt;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MemoItem {
        private Long id;
        private Long documentId;
        private String documentTitle;
        private String memo;
        private String terms;
        private LocalDateTime createdAt;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CommentItem {
        private Long id;
        private Long documentId;
        private String documentTitle;
        private String content;
        private LocalDateTime createdAt;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InquiryItem {
        private Long id;
        private String title;
        private long replyCount;
        private boolean answered;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
    }
}
