package com.project.Transflow.user.service;

import com.project.Transflow.category.entity.Category;
import com.project.Transflow.category.repository.CategoryRepository;
import com.project.Transflow.document.entity.Document;
import com.project.Transflow.document.entity.DocumentComment;
import com.project.Transflow.document.entity.HandoverHistory;
import com.project.Transflow.document.repository.DocumentCommentRepository;
import com.project.Transflow.document.repository.DocumentRepository;
import com.project.Transflow.document.repository.HandoverHistoryRepository;
import com.project.Transflow.inquiry.entity.Inquiry;
import com.project.Transflow.inquiry.repository.InquiryReplyRepository;
import com.project.Transflow.inquiry.repository.InquiryRepository;
import com.project.Transflow.review.entity.Review;
import com.project.Transflow.review.repository.ReviewRepository;
import com.project.Transflow.user.dto.MyActivityResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MyActivityService {

    private final DocumentRepository documentRepository;
    private final ReviewRepository reviewRepository;
    private final HandoverHistoryRepository handoverHistoryRepository;
    private final DocumentCommentRepository documentCommentRepository;
    private final InquiryRepository inquiryRepository;
    private final InquiryReplyRepository inquiryReplyRepository;
    private final CategoryRepository categoryRepository;

    @Transactional(readOnly = true)
    public MyActivityResponse getMyActivity(Long userId) {
        // 1. 카테고리 맵 구성
        Map<Long, String> categoryNameById = new HashMap<>();
        for (Category cat : categoryRepository.findAll()) {
            categoryNameById.put(cat.getId(), cat.getName());
        }

        // 2. 내가 참여한 번역 복사본 수집 (진행 중 + 검토 대기 + 승인/게시 + 반려 후 대기 복귀 포함)
        Map<Long, Document> myDocsMap = new LinkedHashMap<>();
        for (Document d : documentRepository.findMyWorkingAssignments(userId)) {
            if (d.getSourceDocument() != null) {
                myDocsMap.put(d.getId(), d);
            }
        }
        for (Document d : documentRepository.findByCreatedBy_Id(userId)) {
            if (d.getSourceDocument() != null) {
                myDocsMap.putIfAbsent(d.getId(), d);
            }
        }
        List<Document> myDocs = new ArrayList<>(myDocsMap.values());
        myDocs.sort((a, b) -> {
            LocalDateTime ta = a.getUpdatedAt() != null ? a.getUpdatedAt() : a.getCreatedAt();
            LocalDateTime tb = b.getUpdatedAt() != null ? b.getUpdatedAt() : b.getCreatedAt();
            if (ta == null && tb == null) return 0;
            if (ta == null) return 1;
            if (tb == null) return -1;
            return tb.compareTo(ta);
        });

        // 3. 내 문서들의 최신 리뷰 조회
        List<Long> myDocIds = myDocs.stream().map(Document::getId).collect(Collectors.toList());
        Map<Long, Review> latestReviewByDocId = new HashMap<>();
        List<Review> allMyDocReviews = Collections.emptyList();
        if (!myDocIds.isEmpty()) {
            allMyDocReviews = reviewRepository.findByDocumentIdsWithDocumentAndReviewerOrderByUpdatedAtDesc(myDocIds);
            for (Review r : allMyDocReviews) {
                if (r.getDocument() != null) {
                    latestReviewByDocId.putIfAbsent(r.getDocument().getId(), r);
                }
            }
        }

        // 4. 내가 작성한 메모 (HandoverHistory)
        List<HandoverHistory> myHandovers = handoverHistoryRepository.findByHandedOverBy_IdOrderByCreatedAtDesc(userId);
        Set<Long> docIdsWithMyMemo = new HashSet<>();
        List<MyActivityResponse.MemoItem> memoItems = new ArrayList<>();
        for (HandoverHistory h : myHandovers) {
            if (h.getDocument() == null) continue;
            docIdsWithMyMemo.add(h.getDocument().getId());
            memoItems.add(MyActivityResponse.MemoItem.builder()
                    .id(h.getId())
                    .documentId(h.getDocument().getId())
                    .documentTitle(h.getDocument().getTitle())
                    .memo(h.getMemo())
                    .terms(h.getTerms())
                    .createdAt(h.getCreatedAt())
                    .build());
        }

        // 5. 내가 작성한 문서 채팅 (DocumentComment)
        List<DocumentComment> myComments = documentCommentRepository.findByAuthor_IdWithDocumentOrderByCreatedAtDesc(userId);
        List<MyActivityResponse.CommentItem> commentItems = new ArrayList<>();
        for (DocumentComment c : myComments) {
            if (c.getDocument() == null) continue;
            commentItems.add(MyActivityResponse.CommentItem.builder()
                    .id(c.getId())
                    .documentId(c.getDocument().getId())
                    .documentTitle(c.getDocument().getTitle())
                    .content(c.getContent())
                    .createdAt(c.getCreatedAt())
                    .build());
        }

        // 6. 내가 작성한 문의 (Inquiry)
        List<Inquiry> myInquiries = inquiryRepository.findByAuthor_Id(userId);
        myInquiries.sort((a, b) -> {
            LocalDateTime ta = a.getCreatedAt();
            LocalDateTime tb = b.getCreatedAt();
            if (ta == null && tb == null) return 0;
            if (ta == null) return 1;
            if (tb == null) return -1;
            return tb.compareTo(ta);
        });
        List<MyActivityResponse.InquiryItem> inquiryItems = new ArrayList<>();
        for (Inquiry inq : myInquiries) {
            long replyCount = inquiryReplyRepository.countByInquiryIdAndDeletedAtIsNull(inq.getId());
            inquiryItems.add(MyActivityResponse.InquiryItem.builder()
                    .id(inq.getId())
                    .title(inq.getTitle())
                    .replyCount(replyCount)
                    .answered(replyCount > 0)
                    .createdAt(inq.getCreatedAt())
                    .updatedAt(inq.getUpdatedAt())
                    .build());
        }

        // 7. 번역 이력 리스트 + 요약 수치 + 카테고리 분포 계산
        int inTranslationCount = 0;
        int pendingReviewCount = 0;
        int completedCount = 0;
        int rejectedCount = 0;
        long totalCompletedChars = 0L;

        Map<String, CategoryAccumulator> categoryAccMap = new LinkedHashMap<>();
        List<MyActivityResponse.TranslationItem> translationItems = new ArrayList<>();

        for (Document doc : myDocs) {
            Review latestReview = latestReviewByDocId.get(doc.getId());
            String status = doc.getStatus();
            String reviewStatus = latestReview != null ? latestReview.getStatus() : null;

            boolean isCompleted = "APPROVED".equals(status) || "PUBLISHED".equals(status);
            boolean isPendingReview = "PENDING_REVIEW".equals(status);
            boolean isRejected = "REJECTED".equals(reviewStatus) && !isCompleted && !isPendingReview;
            boolean isInTranslation = "IN_TRANSLATION".equals(status) && !isRejected;

            if (isCompleted) {
                completedCount++;
                if (doc.getEstimatedLength() != null) {
                    totalCompletedChars += doc.getEstimatedLength();
                }
            } else if (isPendingReview) {
                pendingReviewCount++;
            } else if (isRejected) {
                rejectedCount++;
            } else if (isInTranslation) {
                inTranslationCount++;
            }

            Long catId = doc.getCategoryId();
            String catName = catId != null ? categoryNameById.getOrDefault(catId, "미분류") : "미분류";
            // 대분류 기준 그룹핑 ("대분류-소분류" 형태면 대분류 이름 사용)
            String majorName = catName.contains("-") ? catName.substring(0, catName.indexOf("-")).trim() : catName;
            CategoryAccumulator acc = categoryAccMap.computeIfAbsent(
                    majorName, k -> new CategoryAccumulator(catId, majorName));
            acc.count++;
            if (isCompleted) {
                acc.completedCount++;
                if (doc.getEstimatedLength() != null) {
                    acc.totalChars += doc.getEstimatedLength();
                }
            }

            translationItems.add(MyActivityResponse.TranslationItem.builder()
                    .documentId(doc.getId())
                    .sourceDocumentId(doc.getSourceDocument() != null ? doc.getSourceDocument().getId() : null)
                    .title(doc.getTitle())
                    .categoryId(catId)
                    .categoryName(catName)
                    .status(status)
                    .estimatedLength(doc.getEstimatedLength())
                    .createdAt(doc.getCreatedAt())
                    .updatedAt(doc.getUpdatedAt())
                    .latestReviewStatus(reviewStatus)
                    .reviewComment(latestReview != null ? latestReview.getComment() : null)
                    .reviewerName(latestReview != null && latestReview.getReviewer() != null
                            ? latestReview.getReviewer().getName() : null)
                    .reviewedAt(latestReview != null ? latestReview.getReviewedAt() : null)
                    .publishedUrl(latestReview != null ? latestReview.getPublishedUrl() : null)
                    .publishedAt(latestReview != null ? latestReview.getPublishedAt() : null)
                    .publishStatus(latestReview != null ? latestReview.getPublishStatus() : null)
                    .hasMemo(docIdsWithMyMemo.contains(doc.getId()))
                    .build());
        }

        List<MyActivityResponse.CategoryStat> categoryStats = categoryAccMap.values().stream()
                .sorted((a, b) -> Integer.compare(b.count, a.count))
                .map(acc -> MyActivityResponse.CategoryStat.builder()
                        .categoryId(acc.categoryId)
                        .categoryName(acc.categoryName)
                        .count(acc.count)
                        .completedCount(acc.completedCount)
                        .totalChars(acc.totalChars)
                        .build())
                .collect(Collectors.toList());

        // 8. 최근 활동 타임라인 조합 (최신순 최대 50건)
        List<MyActivityResponse.TimelineItem> timeline = new ArrayList<>();
        for (Document doc : myDocs) {
            if (doc.getCreatedAt() != null) {
                timeline.add(MyActivityResponse.TimelineItem.builder()
                        .type("STARTED")
                        .title(doc.getTitle())
                        .description("번역 작업을 시작했습니다.")
                        .targetId(doc.getId())
                        .targetType("DOCUMENT")
                        .createdAt(doc.getCreatedAt())
                        .build());
            }
        }
        for (Review r : allMyDocReviews) {
            if (r.getDocument() == null) continue;
            if ("APPROVED".equals(r.getStatus())) {
                LocalDateTime at = r.getFinalApprovalAt() != null ? r.getFinalApprovalAt() : r.getUpdatedAt();
                timeline.add(MyActivityResponse.TimelineItem.builder()
                        .type("APPROVED")
                        .title(r.getDocument().getTitle())
                        .description(r.getComment() != null && !r.getComment().isBlank()
                                ? "번역이 승인되었습니다 · " + r.getComment()
                                : "번역이 승인되었습니다.")
                        .targetId(r.getDocument().getId())
                        .targetType("DOCUMENT")
                        .createdAt(at)
                        .build());
                if ("SUCCESS".equals(r.getPublishStatus()) && r.getPublishedAt() != null) {
                    timeline.add(MyActivityResponse.TimelineItem.builder()
                            .type("PUBLISHED")
                            .title(r.getDocument().getTitle())
                            .description("creation.kr에 게시되었습니다.")
                            .targetId(r.getDocument().getId())
                            .targetType("DOCUMENT")
                            .createdAt(r.getPublishedAt())
                            .build());
                }
            } else if ("REJECTED".equals(r.getStatus())) {
                LocalDateTime at = r.getReviewedAt() != null ? r.getReviewedAt() : r.getUpdatedAt();
                timeline.add(MyActivityResponse.TimelineItem.builder()
                        .type("REJECTED")
                        .title(r.getDocument().getTitle())
                        .description(r.getComment() != null && !r.getComment().isBlank()
                                ? "반려됨 · 사유: " + r.getComment()
                                : "검토 결과 반려되었습니다.")
                        .targetId(r.getDocument().getId())
                        .targetType("DOCUMENT")
                        .createdAt(at)
                        .build());
            } else if ("PENDING".equals(r.getStatus())) {
                timeline.add(MyActivityResponse.TimelineItem.builder()
                        .type("SUBMITTED_REVIEW")
                        .title(r.getDocument().getTitle())
                        .description("번역을 완료하고 검토를 요청했습니다.")
                        .targetId(r.getDocument().getId())
                        .targetType("DOCUMENT")
                        .createdAt(r.getCreatedAt())
                        .build());
            }
        }
        for (MyActivityResponse.MemoItem m : memoItems) {
            timeline.add(MyActivityResponse.TimelineItem.builder()
                    .type("MEMO")
                    .title(m.getDocumentTitle())
                    .description("작업 메모를 남겼습니다 · " + truncate(m.getMemo(), 60))
                    .targetId(m.getDocumentId())
                    .targetType("DOCUMENT")
                    .createdAt(m.getCreatedAt())
                    .build());
        }
        for (MyActivityResponse.CommentItem c : commentItems) {
            timeline.add(MyActivityResponse.TimelineItem.builder()
                    .type("COMMENT")
                    .title(c.getDocumentTitle())
                    .description("문서 채팅을 남겼습니다 · " + truncate(c.getContent(), 60))
                    .targetId(c.getDocumentId())
                    .targetType("DOCUMENT")
                    .createdAt(c.getCreatedAt())
                    .build());
        }
        for (MyActivityResponse.InquiryItem inq : inquiryItems) {
            timeline.add(MyActivityResponse.TimelineItem.builder()
                    .type("INQUIRY")
                    .title(inq.getTitle())
                    .description(inq.isAnswered()
                            ? "문의 글을 작성했습니다 (답변 " + inq.getReplyCount() + "건)"
                            : "문의 글을 작성했습니다 (답변 대기 중)")
                    .targetId(inq.getId())
                    .targetType("INQUIRY")
                    .createdAt(inq.getCreatedAt())
                    .build());
        }

        timeline.sort((a, b) -> {
            if (a.getCreatedAt() == null && b.getCreatedAt() == null) return 0;
            if (a.getCreatedAt() == null) return 1;
            if (b.getCreatedAt() == null) return -1;
            return b.getCreatedAt().compareTo(a.getCreatedAt());
        });
        if (timeline.size() > 50) {
            timeline = new ArrayList<>(timeline.subList(0, 50));
        }

        MyActivityResponse.Summary summary = MyActivityResponse.Summary.builder()
                .inTranslationCount(inTranslationCount)
                .pendingReviewCount(pendingReviewCount)
                .completedCount(completedCount)
                .rejectedCount(rejectedCount)
                .totalCompletedChars(totalCompletedChars)
                .totalMemosCount(memoItems.size())
                .totalCommentsCount(commentItems.size())
                .totalInquiriesCount(inquiryItems.size())
                .build();

        return MyActivityResponse.builder()
                .summary(summary)
                .categoryStats(categoryStats)
                .translations(translationItems)
                .timeline(timeline)
                .memos(memoItems)
                .comments(commentItems)
                .inquiries(inquiryItems)
                .build();
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return "";
        String cleaned = text.replaceAll("\\s+", " ").trim();
        if (cleaned.length() <= maxLen) return cleaned;
        return cleaned.substring(0, maxLen) + "…";
    }

    private static class CategoryAccumulator {
        final Long categoryId;
        final String categoryName;
        int count = 0;
        int completedCount = 0;
        long totalChars = 0L;

        CategoryAccumulator(Long categoryId, String categoryName) {
            this.categoryId = categoryId;
            this.categoryName = categoryName;
        }
    }
}
