package com.project.Transflow.document.controller;

import com.project.Transflow.admin.util.AdminAuthUtil;
import com.project.Transflow.document.dto.DashboardSummaryResponse;
import com.project.Transflow.document.dto.CompleteTranslationRequest;
import com.project.Transflow.document.dto.CreateDocumentRequest;
import com.project.Transflow.document.dto.CreateDocumentVersionRequest;
import com.project.Transflow.document.dto.DocumentResponse;
import com.project.Transflow.document.dto.DocumentVersionResponse;
import com.project.Transflow.document.dto.HandoverRequest;
import com.project.Transflow.document.dto.SourceListEnrichmentRequest;
import com.project.Transflow.document.dto.SourceListEnrichmentResponse;
import com.project.Transflow.document.dto.UpdateDocumentRequest;
import com.project.Transflow.document.service.DocumentService;
import com.project.Transflow.document.service.HandoverHistoryService;
import com.project.Transflow.document.service.DocumentVersionService;
import com.project.Transflow.notification.service.TranslationNotificationMailService;
import com.project.Transflow.review.service.ReviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.project.Transflow.user.entity.User;
import com.project.Transflow.user.repository.UserRepository;

@Slf4j
@RestController
@RequestMapping("/api/documents")
@RequiredArgsConstructor
@Tag(name = "문서 API", description = "문서 관리 API")
@SecurityRequirement(name = "JWT")
public class DocumentController {

    private final DocumentService documentService;
    private final DocumentVersionService versionService;
    private final HandoverHistoryService handoverHistoryService;
    private final AdminAuthUtil adminAuthUtil;
    private final UserRepository userRepository;
    private final TranslationNotificationMailService translationNotificationMailService;
    private final ReviewService reviewService;

    @Operation(
            summary = "문서 생성",
            description = "새로운 문서를 생성합니다. 권한: 관리자 이상 (roleLevel 1, 2)"
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "문서 생성 성공",
                    content = @Content(schema = @Schema(implementation = DocumentResponse.class))),
            @ApiResponse(responseCode = "400", description = "잘못된 요청"),
            @ApiResponse(responseCode = "403", description = "권한 없음 (관리자 권한 필요)")
    })
    @PostMapping
    public ResponseEntity<DocumentResponse> createDocument(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Valid @RequestBody CreateDocumentRequest request) {

        // 개발 단계: 헤더가 없으면 기본 사용자 ID 사용 (null 허용)
        Long createdById = null;
        if (authHeader != null && !authHeader.isEmpty()) {
            // 권한 체크 (관리자 이상) - 헤더가 있을 때만
            Integer roleLevel = adminAuthUtil.getRoleLevelFromToken(authHeader);
            log.info("문서 생성 요청 - roleLevel: {}, authHeader: {}", roleLevel, authHeader != null ? "present" : "null");
            
            if (!adminAuthUtil.isAdminOrAbove(authHeader)) {
                log.warn("권한 없음 - roleLevel: {}", roleLevel);
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(null);
            }
            createdById = adminAuthUtil.getUserIdFromToken(authHeader);
            log.info("문서 생성 승인 - userId: {}, roleLevel: {}", createdById, roleLevel);
        } else {
            log.warn("Authorization 헤더가 없습니다. 기본 사용자로 진행합니다.");
        }
        // 헤더가 없으면 createdById는 null로 전달 (서비스에서 처리)

        DocumentResponse response = documentService.createDocument(request, createdById);
        return ResponseEntity.ok(response);
    }

    @Operation(
            summary = "문서 목록 조회",
            description = "모든 문서 목록을 조회합니다. 검색 및 필터링 지원"
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공")
    })
    @GetMapping
    public ResponseEntity<List<DocumentResponse>> getAllDocuments(
            @Parameter(description = "상태 필터", example = "PENDING_TRANSLATION")
            @RequestParam(required = false) String status,
            @Parameter(description = "카테고리 ID 필터", example = "1")
            @RequestParam(required = false) Long categoryId,
            @Parameter(description = "PENDING_TRANSLATION 상태 제외 여부", example = "true")
            @RequestParam(required = false, defaultValue = "false") Boolean excludePendingTranslation,
            @Parameter(description = "원문만 조회(복사본 제외). 번역 대기 목록에서 원문이 사라지지 않도록 할 때 사용", example = "true")
            @RequestParam(required = false, defaultValue = "false") Boolean sourcesOnly,
            @Parameter(description = "제목 검색", example = "문서 제목")
            @RequestParam(required = false) String title) {

        List<DocumentResponse> documents;
        
        // 원문만 조회: URL 중복 제거 없이 원문만 반환 (번역 대기 목록에서 누가 작업을 시작해도 원문이 계속 보이도록)
        if (Boolean.TRUE.equals(sourcesOnly)) {
            documents = documentService.findSourceDocumentsOnly();
        } else if (title != null && !title.trim().isEmpty()) {
        // 제목 검색이 있으면 검색 결과 사용
            if (status != null && "PENDING_TRANSLATION".equals(status)) {
                documents = documentService.findPendingTranslationSourcesNotFinalized().stream()
                        .filter(doc -> doc.getTitle() != null && doc.getTitle().toLowerCase().contains(title.trim().toLowerCase()))
                        .collect(java.util.stream.Collectors.toList());
            } else {
                documents = documentService.findByTitleContaining(title.trim());
                if (status != null) {
                    documents = documents.stream()
                            .filter(doc -> doc.getStatus().equals(status))
                            .collect(java.util.stream.Collectors.toList());
                }
            }
            if (categoryId != null) {
                documents = documents.stream()
                        .filter(doc -> doc.getCategoryId() != null && doc.getCategoryId().equals(categoryId))
                        .collect(java.util.stream.Collectors.toList());
            }
        } else if (status != null && categoryId != null) {
            // 상태와 카테고리로 필터링
            documents = "PENDING_TRANSLATION".equals(status)
                    ? documentService.findPendingTranslationSourcesNotFinalized()
                    : documentService.findByStatus(status);
            documents = documents.stream()
                    .filter(doc -> doc.getCategoryId() != null && doc.getCategoryId().equals(categoryId))
                    .collect(java.util.stream.Collectors.toList());
        } else if (status != null) {
            documents = "PENDING_TRANSLATION".equals(status)
                    ? documentService.findPendingTranslationSourcesNotFinalized()
                    : documentService.findByStatus(status);
        } else if (categoryId != null) {
            documents = documentService.findByCategoryId(categoryId);
        } else {
            // excludePendingTranslation이 true이면 PENDING_TRANSLATION 제외
            if (excludePendingTranslation) {
                documents = documentService.findAllExcludingPendingTranslation();
            } else {
                documents = documentService.findAll();
            }
        }

        return ResponseEntity.ok(documents);
    }

    @Operation(
            summary = "인계 요청 문서 목록",
            description = "handover_history가 있는 문서를 인계 시각 내림차순으로 반환합니다. "
                    + "전체 문서 목록과 달리 URL 중복 제거를 하지 않습니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공")
    })
    @GetMapping("/handovers")
    public ResponseEntity<List<DocumentResponse>> getHandoverDocuments() {
        return ResponseEntity.ok(documentService.findDocumentsWithHandover());
    }

    @Operation(
            summary = "검토 대기 리뷰 보장",
            description = "문서가 검토 대기인데 PENDING 리뷰가 없을 때 최신 수동 번역 버전 기준으로 생성·복구합니다."
    )
    @PostMapping("/{documentId}/ensure-pending-review")
    public ResponseEntity<?> ensurePendingReview(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long documentId) {
        if (authHeader == null || authHeader.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            return reviewService.ensurePendingReviewForLatestManualTranslation(documentId)
                    .<ResponseEntity<?>>map(ResponseEntity::ok)
                    .orElse(ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of(
                            "message", "수동 번역 버전이 없어 검토 대기 리뷰를 만들 수 없습니다.")));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @Operation(
            summary = "원문별 번역 중(IN_TRANSLATION) 복사본 개수 배치 조회",
            description = "번역 대기 목록 인원 칸용. 복사본 전체 목록 없이 개수만 반환합니다."
    )
    @PostMapping("/in-translation-copy-counts")
    public ResponseEntity<Map<Long, Long>> countInTranslationCopiesBySourceIds(
            @RequestBody(required = false) List<Long> sourceDocumentIds) {
        if (sourceDocumentIds == null) {
            return ResponseEntity.ok(Collections.emptyMap());
        }
        return ResponseEntity.ok(documentService.countInTranslationCopiesBySourceIds(sourceDocumentIds));
    }

    @Operation(
            summary = "원문 목록 배치 메타 조회",
            description = "복사본 요약·내 IN_TRANSLATION 원문·진행률 문단 수를 한 번에 반환합니다 (목록 N+1 방지)."
    )
    @PostMapping("/source-list-enrichment")
    public ResponseEntity<SourceListEnrichmentResponse> getSourceListEnrichment(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody(required = false) SourceListEnrichmentRequest request) {
        Long userId = null;
        if (authHeader != null && !authHeader.isEmpty()) {
            try {
                userId = adminAuthUtil.getUserIdFromToken(authHeader);
            } catch (Exception e) {
                log.warn("토큰에서 사용자 ID 추출 실패: {}", e.getMessage());
            }
        }
        if (request == null) {
            request = new SourceListEnrichmentRequest();
        }
        return ResponseEntity.ok(documentService.buildSourceListEnrichment(request, userId));
    }

    @Operation(
            summary = "대시보드 요약 조회",
            description = "대시보드 카드에 필요한 데이터를 한 번에 반환합니다 (다중 상태 목록·개별 문서 조회 대체)."
    )
    @GetMapping("/dashboard-summary")
    public ResponseEntity<DashboardSummaryResponse> getDashboardSummary(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader) {
        Long userId = null;
        if (authHeader != null && !authHeader.isEmpty()) {
            try {
                userId = adminAuthUtil.getUserIdFromToken(authHeader);
            } catch (Exception e) {
                log.warn("토큰에서 사용자 ID 추출 실패: {}", e.getMessage());
            }
        }
        boolean isAdmin = adminAuthUtil.isAdminOrAbove(authHeader);
        return ResponseEntity.ok(documentService.getDashboardSummary(userId, isAdmin));
    }

    @Operation(
            summary = "내가 작업 중인 복사본 목록",
            description = "현재 사용자의 번역 중·검토·승인·게시 복사본을 경량 목록으로 반환합니다."
    )
    @GetMapping("/my-working-assignments")
    public ResponseEntity<List<DocumentResponse>> getMyWorkingAssignments(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader) {
        Long userId = null;
        if (authHeader != null && !authHeader.isEmpty()) {
            try {
                userId = adminAuthUtil.getUserIdFromToken(authHeader);
            } catch (Exception e) {
                log.warn("토큰에서 사용자 ID 추출 실패: {}", e.getMessage());
            }
        }
        if (userId == null) {
            return ResponseEntity.ok(Collections.emptyList());
        }
        return ResponseEntity.ok(documentService.findMyWorkingAssignments(userId));
    }

    @Operation(
            summary = "문서 id 목록으로 경량 조회",
            description = "원문 배치 로드용. handover/review N+1 없이 목록 필드만 반환합니다."
    )
    @PostMapping("/list-by-ids")
    public ResponseEntity<List<DocumentResponse>> getDocumentsByIds(
            @RequestBody(required = false) List<Long> documentIds) {
        if (documentIds == null || documentIds.isEmpty()) {
            return ResponseEntity.ok(Collections.emptyList());
        }
        return ResponseEntity.ok(documentService.findByIdsForList(documentIds));
    }

    @Operation(
            summary = "URL 중복 체크",
            description = "해당 URL로 이미 문서가 존재하는지 확인합니다. 초벌 번역 중복 방지용."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공")
    })
    @GetMapping("/check-url")
    public ResponseEntity<Map<String, Object>> checkUrlExists(
            @Parameter(description = "검사할 URL", required = true) @RequestParam String url) {
        boolean exists = documentService.existsByOriginalUrl(url);
        return ResponseEntity.ok(Map.of("exists", exists));
    }

    @Operation(
            summary = "문서 상세 조회",
            description = "문서 ID로 문서 상세 정보를 조회합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공",
                    content = @Content(schema = @Schema(implementation = DocumentResponse.class))),
            @ApiResponse(responseCode = "404", description = "문서를 찾을 수 없음")
    })
    @GetMapping("/{id}")
    public ResponseEntity<DocumentResponse> getDocumentById(
            @Parameter(description = "문서 ID", required = true, example = "1")
            @PathVariable Long id) {

        return documentService.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @Operation(
            summary = "원문의 복사본 목록 조회",
            description = "해당 원문에서 파생된 복사본(다른 사람 작업 중인 번역) 목록을 조회합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공")
    })
    @GetMapping("/{sourceDocumentId}/copies")
    public ResponseEntity<List<DocumentResponse>> getCopiesBySourceId(
            @Parameter(description = "원문 문서 ID", required = true) @PathVariable Long sourceDocumentId) {
        return ResponseEntity.ok(documentService.findCopiesBySourceDocumentId(sourceDocumentId));
    }

    @Operation(
            summary = "내 복사본 조회",
            description = "현재 로그인 사용자가 해당 원문에서 만든 복사본이 있는지 조회합니다. 번역 시작 전 중복 방지용."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "복사본 있음", content = @Content(schema = @Schema(implementation = DocumentResponse.class))),
            @ApiResponse(responseCode = "404", description = "복사본 없음")
    })
    @GetMapping("/{sourceDocumentId}/my-copy")
    public ResponseEntity<DocumentResponse> getMyCopyBySourceId(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Parameter(description = "원문 문서 ID", required = true) @PathVariable Long sourceDocumentId) {
        Long userId = null;
        if (authHeader != null && !authHeader.isEmpty()) {
            try {
                userId = adminAuthUtil.getUserIdFromToken(authHeader);
            } catch (Exception e) {
                log.warn("토큰에서 사용자 ID 추출 실패: {}", e.getMessage());
            }
        }
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return documentService.findMyCopyBySourceId(sourceDocumentId, userId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @Operation(
            summary = "번역 시작 (복사본 생성)",
            description = "원문 문서에서 번역용 복사본을 생성하고 해당 문서로 작업을 시작합니다. 봉사자/관리자 모두 사용 가능. 락 없이 본인 전용 문서가 생성됩니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "복사본 생성 성공",
                    content = @Content(schema = @Schema(implementation = DocumentResponse.class))),
            @ApiResponse(responseCode = "400", description = "원문이 아니거나 잘못된 요청"),
            @ApiResponse(responseCode = "404", description = "원문 문서를 찾을 수 없음")
    })
    @PostMapping("/{documentId}/start-translation")
    public ResponseEntity<DocumentResponse> startTranslation(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Parameter(description = "원문 문서 ID", required = true, example = "1")
            @PathVariable Long documentId,
            @Parameter(description = "기존 진행 중 내 복사본을 삭제하고 새로 시작할지 여부")
            @RequestParam(defaultValue = "false") boolean replaceExisting) {

        Long userId = null;
        if (authHeader != null && !authHeader.isEmpty()) {
            try {
                userId = adminAuthUtil.getUserIdFromToken(authHeader);
            } catch (Exception e) {
                log.warn("토큰에서 사용자 ID 추출 실패: {}", e.getMessage());
            }
        }
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        DocumentResponse response = documentService.createCopyForTranslation(documentId, userId, replaceExisting);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @Operation(
            summary = "이어받기 (다른 사용자 번역 복사본 생성)",
            description = "다른 사용자의 번역 문서를 이어받아 본인 전용 새 복사본을 생성합니다. 봉사자/관리자 모두 사용 가능합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "복사본 생성 성공",
                    content = @Content(schema = @Schema(implementation = DocumentResponse.class))),
            @ApiResponse(responseCode = "401", description = "인증 필요"),
            @ApiResponse(responseCode = "404", description = "문서를 찾을 수 없음"),
            @ApiResponse(responseCode = "409", description = "이미 동일 원문에 진행 중인 내 작업본 존재")
    })
    @PostMapping("/{documentId}/copy-for-continuation")
    public ResponseEntity<DocumentResponse> copyForContinuation(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Parameter(description = "이어받을 문서 ID", required = true, example = "1")
            @PathVariable Long documentId,
            @Parameter(description = "기존 진행 중 내 복사본을 삭제하고 이어받을지 여부")
            @RequestParam(defaultValue = "false") boolean replaceExisting) {

        if (authHeader == null || authHeader.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Long userId;
        try {
            userId = adminAuthUtil.getUserIdFromToken(authHeader);
        } catch (Exception e) {
            log.warn("토큰에서 사용자 ID 추출 실패: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        DocumentResponse response = documentService.createCopyForContinuation(documentId, userId, replaceExisting);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @Operation(
            summary = "관리자 번역 세션 시작",
            description = "중앙/최고 관리자가 복사본에서 번역 작업을 시작할 때 호출합니다. 동일 원문의 봉사자 임시저장/완료를 막습니다."
    )
    @PostMapping("/{documentId}/admin-translation-session")
    public ResponseEntity<Map<String, Object>> startAdminTranslationSession(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long documentId) {
        if (authHeader == null || authHeader.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!adminAuthUtil.isAdminOrAbove(authHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("success", false, "message", "관리자 권한이 필요합니다."));
        }
        Long userId = adminAuthUtil.getUserIdFromToken(authHeader);
        documentService.startAdminTranslationSession(documentId, userId);
        return ResponseEntity.ok(Map.of("success", true, "message", "관리자 번역 세션이 시작되었습니다."));
    }

    @Operation(summary = "관리자 번역 세션 하트비트", description = "작업 중 주기적으로 호출해 세션을 유지합니다.")
    @PutMapping("/{documentId}/admin-translation-session/heartbeat")
    public ResponseEntity<Map<String, Object>> heartbeatAdminTranslationSession(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long documentId) {
        if (authHeader == null || authHeader.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!adminAuthUtil.isAdminOrAbove(authHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Long userId = adminAuthUtil.getUserIdFromToken(authHeader);
        documentService.heartbeatAdminTranslationSession(documentId, userId);
        return ResponseEntity.ok(Map.of("success", true));
    }

    @Operation(summary = "관리자 번역 세션 종료", description = "번역 화면을 벗어날 때 호출합니다.")
    @DeleteMapping("/{documentId}/admin-translation-session")
    public ResponseEntity<Map<String, Object>> endAdminTranslationSession(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @PathVariable Long documentId) {
        if (authHeader == null || authHeader.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!adminAuthUtil.isAdminOrAbove(authHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Long userId = adminAuthUtil.getUserIdFromToken(authHeader);
        documentService.endAdminTranslationSession(documentId, userId);
        return ResponseEntity.ok(Map.of("success", true, "message", "세션이 종료되었습니다."));
    }

    @Operation(
            summary = "번역 완료",
            description = "번역 작업을 완료하고 검토 대기 상태로 변경합니다. (락 없이 문서에 직접 저장)"
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "완료 성공"),
            @ApiResponse(responseCode = "401", description = "인증 필요")
    })
    @PostMapping("/{documentId}/complete")
    public ResponseEntity<Map<String, Object>> completeTranslation(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Parameter(description = "문서 ID", required = true) @PathVariable Long documentId,
            @Valid @RequestBody CompleteTranslationRequest request) {

        Long userId = null;
        if (authHeader != null && !authHeader.isEmpty()) {
            try {
                userId = adminAuthUtil.getUserIdFromToken(authHeader);
            } catch (Exception e) {
                log.warn("토큰에서 사용자 ID 추출 실패: {}", e.getMessage());
            }
        }
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Integer roleLevel = adminAuthUtil.getRoleLevelFromToken(authHeader);
        try {
            documentService.completeTranslation(documentId, request, userId, roleLevel);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            log.error("번역 완료 DB 제약 위반: documentId={}", documentId, e);
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                    "success", false,
                    "message", "번역 완료 처리 중 데이터 충돌이 발생했습니다. 관리자에게 문의하거나 잠시 후 다시 시도해주세요."));
        } catch (Exception e) {
            log.error("번역 완료 실패: documentId={}", documentId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of(
                    "success", false,
                    "message", e.getMessage() != null ? e.getMessage() : "번역 완료 처리에 실패했습니다."));
        }

        String documentTitle = documentService.findById(documentId)
                .map(DocumentResponse::getTitle)
                .orElse("(제목 없음)");
        try {
            translationNotificationMailService.sendTranslationCompletedToAdmins(documentId, documentTitle);
        } catch (Exception e) {
            log.error("번역 완료 알림 메일 발송 실패: documentId={}", documentId, e);
        }

        return ResponseEntity.ok(Map.of("success", true, "message", "번역이 완료되었습니다.", "status", "PENDING_REVIEW"));
    }

    @Operation(
            summary = "임시 저장",
            description = "번역 작업 중 완료된 문단 정보를 문서에 임시 저장합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "저장 성공"),
            @ApiResponse(responseCode = "401", description = "인증 필요")
    })
    @PutMapping("/{documentId}/translation")
    public ResponseEntity<Map<String, Object>> saveTranslation(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Parameter(description = "문서 ID", required = true) @PathVariable Long documentId,
            @Valid @RequestBody CompleteTranslationRequest request) {

        Long userId = null;
        if (authHeader != null && !authHeader.isEmpty()) {
            try {
                userId = adminAuthUtil.getUserIdFromToken(authHeader);
            } catch (Exception e) {
                log.warn("토큰에서 사용자 ID 추출 실패: {}", e.getMessage());
            }
        }
        if (userId == null) {
            userId = userRepository.findAll().stream()
                    .filter(u -> u.getRoleLevel() != null && u.getRoleLevel() <= 2)
                    .findFirst()
                    .map(User::getId)
                    .orElseGet(() -> userRepository.findAll().isEmpty() ? null : userRepository.findAll().get(0).getId());
            if (userId == null) {
                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("success", false, "message", "시스템에 사용자가 없습니다. 먼저 로그인하거나 사용자를 생성해주세요."));
            }
            log.warn("Authorization 없음: 기본 사용자 ID {} 사용", userId);
        }
        Integer roleLevel = authHeader != null && !authHeader.isEmpty()
                ? adminAuthUtil.getRoleLevelFromToken(authHeader)
                : null;
        documentService.assertVolunteerCanEditTranslation(documentId, userId, roleLevel);

        CreateDocumentVersionRequest versionRequest = new CreateDocumentVersionRequest();
        versionRequest.setVersionType("MANUAL_TRANSLATION");
        versionRequest.setContent(request.getContent());
        versionRequest.setIsFinal(false);
        versionService.createVersion(documentId, versionRequest, userId);

        UpdateDocumentRequest updateRequest = new UpdateDocumentRequest();
        updateRequest.setCompletedParagraphs(request.getCompletedParagraphs());
        documentService.updateDocument(documentId, updateRequest, userId);
        return ResponseEntity.ok(Map.of("success", true, "message", "저장되었습니다."));
    }

    @Operation(
            summary = "인계 요청",
            description = "번역 중인 문서에 인계 메모를 남깁니다. 인계 요청 문서 목록에 표시됩니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "인계 요청 성공"),
            @ApiResponse(responseCode = "401", description = "인증 필요"),
            @ApiResponse(responseCode = "404", description = "문서를 찾을 수 없음")
    })
    @PostMapping("/{documentId}/handover")
    public ResponseEntity<Map<String, Object>> handover(
            @Parameter(hidden = true) @RequestHeader(value = "Authorization", required = false) String authHeader,
            @Parameter(description = "문서 ID", required = true) @PathVariable Long documentId,
            @Valid @RequestBody HandoverRequest request) {

        Long userId = null;
        if (authHeader != null && !authHeader.isEmpty()) {
            try {
                userId = adminAuthUtil.getUserIdFromToken(authHeader);
            } catch (Exception e) {
                log.warn("토큰에서 사용자 ID 추출 실패: {}", e.getMessage());
            }
        }
        Integer handoverRoleLevel = authHeader != null && !authHeader.isEmpty()
                ? adminAuthUtil.getRoleLevelFromToken(authHeader)
                : null;
        documentService.assertVolunteerCanEditTranslation(documentId, userId, handoverRoleLevel);
        handoverHistoryService.createHandover(documentId, request, userId);
        return ResponseEntity.ok(Map.of("success", true, "message", "인계 요청이 등록되었습니다."));
    }

    @Operation(
            summary = "문서 수정",
            description = "문서 정보를 수정합니다. 권한: 관리자 이상 (roleLevel 1, 2)"
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "수정 성공",
                    content = @Content(schema = @Schema(implementation = DocumentResponse.class))),
            @ApiResponse(responseCode = "400", description = "잘못된 요청"),
            @ApiResponse(responseCode = "403", description = "권한 없음 (관리자 권한 필요)"),
            @ApiResponse(responseCode = "404", description = "문서를 찾을 수 없음")
    })
    @PutMapping("/{id}")
    public ResponseEntity<DocumentResponse> updateDocument(
            @Parameter(hidden = true) @RequestHeader("Authorization") String authHeader,
            @Parameter(description = "문서 ID", required = true, example = "1")
            @PathVariable Long id,
            @Valid @RequestBody UpdateDocumentRequest request) {

        // 권한 체크 (관리자 이상)
        if (!adminAuthUtil.isAdminOrAbove(authHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        Long modifiedById = adminAuthUtil.getUserIdFromToken(authHeader);
        DocumentResponse response = documentService.updateDocument(id, request, modifiedById);
        return ResponseEntity.ok(response);
    }

    @Operation(
            summary = "문서 삭제 (관리자 전체 / 봉사자 본인 작업 중 복사본 중단)",
            description = "관리자는 모든 문서를 삭제할 수 있으며, 일반 봉사자는 본인이 생성한 번역 중(IN_TRANSLATION) 복사본만 작업 중단(삭제)할 수 있습니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "삭제 성공"),
            @ApiResponse(responseCode = "403", description = "권한 없음"),
            @ApiResponse(responseCode = "404", description = "문서를 찾을 수 없음")
    })
    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Object>> deleteDocument(
            @Parameter(hidden = true) @RequestHeader("Authorization") String authHeader,
            @Parameter(description = "문서 ID", required = true, example = "1")
            @PathVariable Long id) {

        if (adminAuthUtil.isAdminOrAbove(authHeader)) {
            documentService.deleteDocument(id);
            return ResponseEntity.ok(Map.of("success", true, "message", "문서가 삭제되었습니다."));
        }

        Long userId = adminAuthUtil.getUserIdFromToken(authHeader);
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        documentService.deleteMyCopy(id, userId);
        return ResponseEntity.ok(Map.of("success", true, "message", "진행 중인 번역 작업이 중단(삭제)되었습니다."));
    }
}

