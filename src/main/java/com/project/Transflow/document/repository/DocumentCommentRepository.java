package com.project.Transflow.document.repository;

import com.project.Transflow.document.entity.DocumentComment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DocumentCommentRepository extends JpaRepository<DocumentComment, Long> {
    List<DocumentComment> findByDocument_IdOrderByCreatedAtAsc(Long documentId);
    void deleteByDocument_Id(Long documentId);

    @Query("SELECT c FROM DocumentComment c JOIN FETCH c.document WHERE c.author.id = :authorId ORDER BY c.createdAt DESC")
    List<DocumentComment> findByAuthor_IdWithDocumentOrderByCreatedAtDesc(@Param("authorId") Long authorId);
}
