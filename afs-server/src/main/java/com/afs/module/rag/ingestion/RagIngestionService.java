package com.afs.module.rag.ingestion;

import com.afs.module.rag.search.FullTextTokenizer;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TextSplitter;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 负责 RAG 文档切分、向量化及全文索引的写入与维护。
 * @author guanwx
 */
@RequiredArgsConstructor
@Service
public class RagIngestionService {

    /** 向量库，写入与删除向量索引 */
    private final VectorStore vectorStore;

    /** JDBC 客户端，维护 rag_chunk 全文索引表 */
    private final JdbcTemplate jdbcTemplate;

    /** 向量库元数据过滤表达式构造器 */
    private final FilterExpressionBuilder filterBuilder = new FilterExpressionBuilder();

    // 中文句子级切分：按句读切分、贪心合并到 400 字、块间重叠 60 字，避免在句中硬切
    private final TextSplitter splitter = new ChineseSentenceTextSplitter();
//    private final TokenTextSplitter splitter = new TokenTextSplitter();

    /** 通义千问文本向量接口单次请求最大条数，超过会返回 400 batch size is invalid */
    private static final int EMBEDDING_BATCH_SIZE = 10;

    /**
     * 将知识库条目写入向量索引与全文索引（已存在时先删后建，幂等重建）。
     *
     * 由 RagIngestionProcessor 在独立线程池中异步调用；
     * 失败由调用方记录状态，检索端短暂不可见新文档。
     *
     * @param id       知识库记录主键
     * @param title    条目标题，同时参与全文检索词项构造
     * @param category 条目分类，用于检索过滤
     * @param content  条目正文，即实际被切分和向量化的内容
     */
    @Transactional
    @CacheEvict(value = "vectorSearch", allEntries = true)
    public void addKnowledgeDocument(Long id, String title, String category, String content) {
        Document source = Document.builder()
                .text(content)
                .metadata("source", "知识库")
                .metadata("title", title)
                .metadata("category", category)
                .metadata("dbId", id.toString())
                .metadata("type", "knowledge")
                .build();
        indexDocument(source, "knowledge", id, title, category);
    }

    /**
     * 将诈骗案例写入向量索引与全文索引（已存在时先删后建，幂等重建）。
     *
     * 由 RagIngestionProcessor 在独立线程池中异步调用。
     *
     * @param id      案例记录主键
     * @param title   案例标题
     * @param type    案例类型，同时作为检索分类（category）
     * @param content 案例经过
     * @param tips    防范提示，与案例经过拼接为同一篇文档后统一切分
     */
    @Transactional
    @CacheEvict(value = "vectorSearch", allEntries = true)
    public void addScamCaseDocument(Long id, String title, String type, String content, String tips) {
        Document source = Document.builder()
                .text("案例经过：" + content + "\n防范提示：" + tips)
                .metadata("source", "诈骗案例")
                .metadata("title", title)
                .metadata("caseType", type)
                .metadata("category", type)
                .metadata("dbId", id.toString())
                .metadata("type", "scamcase")
                .build();
        indexDocument(source, "scamcase", id, title, type);
    }

    /**
     * 单篇文档的索引主流程：先清除旧索引，再切分、向量化并双写 rag_chunk 全文表。
     *
     * @param source     文档对象，包含正文和元数据
     * @param sourceType 文档来源类型（knowledge / scamcase）
     * @param sourceId   文档来源主键（知识库条目 ID / 案例记录 ID）
     * @param title      文档标题
     * @param category   文档分类（知识库条目分类 / 案例类型），参与全文检索词项构造
     */
    private void indexDocument(Document source, String sourceType, Long sourceId, String title, String category) {
        // 先删后建：同一文档重复入库时不会产生残留 chunk
        deleteDocumentIndex(sourceType, sourceId);
        // 将文档切分为多个 chunk，生成 chunk_id 并写入向量库和全文表
        List<Document> splitChunks = splitter.apply(List.of(source));
        List<Document> chunks = new ArrayList<>(splitChunks.size());
        for (int i = 0; i < splitChunks.size(); i++) {
            Document splitChunk = splitChunks.get(i);
            // chunk_id 由 sourceType:sourceId:序号 确定性生成，重建索引时覆盖同一批 ID，天然幂等
            String chunkId = UUID.nameUUIDFromBytes(
                    (sourceType + ":" + sourceId + ":" + i).getBytes(StandardCharsets.UTF_8)).toString();
            chunks.add(Document.builder()
                    .id(chunkId)
                    .text(splitChunk.getText())
                    .metadata(splitChunk.getMetadata())
                    .build());
        }

        if (chunks.isEmpty()) {
            return;
        }

        // 双写：vector_store 供向量召回，rag_chunk 供 PostgreSQL 全文召回，两路以 chunk_id 关联
        // Embedding 接口单次最多 10 条文本，超限会整体返回 400，因此按批写入向量库
        for (int from = 0; from < chunks.size(); from += EMBEDDING_BATCH_SIZE) {
            int to = Math.min(from + EMBEDDING_BATCH_SIZE, chunks.size());
            vectorStore.add(chunks.subList(from, to));
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO rag_chunk "
                        + "(chunk_id, source_type, source_id, title, category, content, search_text) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?) "
                        // 同一文档可能被启动补缺与手动同步并发重建：两个事务都先删后插时，
                        // 后提交的一方会撞主键。改成 upsert 后重复重建天然幂等。
                        + "ON CONFLICT (chunk_id) DO UPDATE SET "
                        + "source_type = EXCLUDED.source_type, "
                        + "source_id = EXCLUDED.source_id, "
                        + "title = EXCLUDED.title, "
                        + "category = EXCLUDED.category, "
                        + "content = EXCLUDED.content, "
                        + "search_text = EXCLUDED.search_text",
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int index) throws SQLException {
                        Document chunk = chunks.get(index);
                        // 标题与分类也参与分词，提升关键词通道对短正文的召回能力
                        List<String> terms = FullTextTokenizer.tokenize(
                                title + " " + category + " " + chunk.getText());
                        ps.setString(1, chunk.getId());
                        ps.setString(2, sourceType);
                        ps.setLong(3, sourceId);
                        ps.setString(4, title);
                        ps.setString(5, category);
                        ps.setString(6, chunk.getText());
                        ps.setString(7, String.join(" ", terms));
                    }

                    @Override
                    public int getBatchSize() {
                        return chunks.size();
                    }
                });
    }

    /**
     * 按来源删除某篇文档的全部索引（向量库按元数据过滤删除，全文表按主键删除）。
     */
    private void deleteDocumentIndex(String sourceType, Long sourceId) {
        var filter = filterBuilder.and(
                filterBuilder.eq("dbId", sourceId.toString()),
                filterBuilder.eq("type", sourceType)
        ).build();
        vectorStore.delete(filter);
        jdbcTemplate.update(
                "DELETE FROM rag_chunk WHERE source_type = ? AND source_id = ?",
                sourceType, sourceId);
    }

    /**
     * 删除指定知识库条目的全部索引。
     */
    @Transactional
    @CacheEvict(value = "vectorSearch", allEntries = true)
    public void deleteKnowledgeDocument(Long id) {
        deleteDocumentIndex("knowledge", id);
    }

    /**
     * 删除指定诈骗案例的全部索引。
     */
    @Transactional
    @CacheEvict(value = "vectorSearch", allEntries = true)
    public void deleteScamCaseDocument(Long id) {
        deleteDocumentIndex("scamcase", id);
    }

    /**
     * 查询指定来源已建立索引的记录主键集合。
     *
     * <p>以 rag_chunk 的实际写入情况判断索引是否存在，供启动时按缺失补齐，
     * 避免依赖可能失真的状态字段。</p>
     *
     * @param sourceType 来源类型（knowledge / scamcase）
     * @return 已建立索引的来源主键集合
     */
    public Set<Long> listIndexedSourceIds(String sourceType) {
        return new HashSet<>(jdbcTemplate.queryForList(
                "SELECT DISTINCT source_id FROM rag_chunk WHERE source_type = ?",
                Long.class, sourceType));
    }
}
