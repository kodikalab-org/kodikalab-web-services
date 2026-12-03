package com.kodika.kodikalab.agent.knowledge;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface KnowledgeChunkRepository extends JpaRepository<KnowledgeChunk, Integer> {

    @Query(value = """
            select * from knowledge_chunk
            where lower(content) like lower(concat('%', :q, '%'))
               or lower(title) like lower(concat('%', :q, '%'))
               or lower(source) like lower(concat('%', :q, '%'))
            order by id desc
            limit :limit
            """, nativeQuery = true)
    List<KnowledgeChunk> lexicalSearch(@Param("q") String query, @Param("limit") int limit);

    @Query(value = """
            select id, source, title, page_number, chunk_index, content, created_at,
                   1 - (embedding <=> cast(:embedding as vector)) as score
            from knowledge_chunk
            where embedding is not null
            order by embedding <=> cast(:embedding as vector)
            limit :limit
            """, nativeQuery = true)
    List<Object[]> vectorSearch(@Param("embedding") String embedding, @Param("limit") int limit);

    @Modifying
    @Transactional
    @Query(value = "update knowledge_chunk set embedding = cast(:embedding as vector) where id = :id", nativeQuery = true)
    void updateEmbedding(@Param("id") Integer id, @Param("embedding") String embedding);
}
