package com.afs.module.knowledge.controller;

import com.afs.common.annotation.RequireRole;
import com.afs.common.Result;
import com.afs.common.constant.Roles;
import com.afs.enums.KnowledgeStatus;
import com.afs.exception.BusinessException;
import com.afs.module.knowledge.dto.AuditSubmitDTO;
import com.afs.module.knowledge.dto.CreateTagDTO;
import com.afs.module.knowledge.dto.KnowledgeUpsertDTO;
import com.afs.module.knowledge.entity.Knowledge;
import com.afs.module.knowledge.entity.KnowledgeAudit;
import com.afs.module.knowledge.entity.KnowledgeTag;
import com.afs.module.knowledge.entity.KnowledgeVersion;
import com.afs.module.knowledge.service.KnowledgeService;
import com.afs.module.knowledge.vo.BatchUploadResultVO;
import com.afs.module.scamcase.service.ScamCaseService;
import com.afs.security.AuthInterceptor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 知识库管理控制器
 *
 * 提供知识库的增删改查、文档上传、向量同步、标签管理、版本控制、审核流程等 REST 接口
 *
 * @author guanwx
 */
@Tag(name = "知识库管理", description = "知识库的增删改查、文档上传、向量同步、标签管理、版本控制、审核流程等接口")
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/knowledge")
@CrossOrigin
public class KnowledgeController {

    /** 知识库业务服务 */
    private final KnowledgeService knowledgeService;

    /** 诈骗案例服务，补齐案例侧缺失的向量索引 */
    private final ScamCaseService scamCaseService;

    /** 上传文件大小上限（10MB） */
    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024;

    // ==================== 基础 CRUD ====================

    /**
     * 获取知识库列表，支持按分类或关键词筛选
     *
     * @param category 分类筛选
     * @param keyword 关键词搜索
     * @return 知识库列表
     */
    @Operation(summary = "获取知识库列表", description = "支持按分类或关键词筛选")
    @GetMapping
    public Result<List<Knowledge>> getKnowledge(
            @Parameter(description = "分类筛选") @RequestParam(required = false) String category,
            @Parameter(description = "关键词搜索") @RequestParam(required = false) String keyword,
            HttpServletRequest request) {
        List<Knowledge> list;
        if (keyword != null && !keyword.isEmpty()) {
            list = knowledgeService.searchKnowledge(keyword);
        } else if (category != null && !category.isEmpty()) {
            list = knowledgeService.getKnowledgeByCategory(category);
        } else {
            list = knowledgeService.getAllKnowledge();
        }
        // 待审核/已拒绝的知识只对管理员可见
        boolean admin = Roles.ADMIN.equals(request.getAttribute(AuthInterceptor.ROLE_ATTRIBUTE));
        if (!admin) {
            list = list.stream()
                    .filter(k -> KnowledgeStatus.ACTIVE.getCode().equals(k.getStatus()))
                    .toList();
        }
        return Result.success(list);
    }

    /**
     * 根据 ID 获取知识库
     *
     * @param id 知识库 ID
     * @return 知识库详情
     */
    @Operation(summary = "根据 ID 获取知识库")
    @GetMapping("/{id}")
    public Result<Knowledge> getKnowledgeById(
            @Parameter(description = "知识库 ID", required = true) @PathVariable Long id,
            HttpServletRequest request) {
        Knowledge knowledge = knowledgeService.getKnowledgeById(id);
        boolean admin = Roles.ADMIN.equals(request.getAttribute(AuthInterceptor.ROLE_ATTRIBUTE));
        if (!admin && knowledge != null && !KnowledgeStatus.ACTIVE.getCode().equals(knowledge.getStatus())) {
            throw BusinessException.notFound("内容不存在");
        }
        return Result.success(knowledge);
    }

    /**
     * 添加知识库
     *
     * @param request 新增知识条目请求
     * @return 创建成功的知识库对象
     */
    @Operation(summary = "添加知识库")
    @RequireRole
    @PostMapping
    public Result<Knowledge> addKnowledge(@RequestBody KnowledgeUpsertDTO request) {
        Knowledge knowledge = new Knowledge();
        knowledge.setTitle(request.getTitle());
        knowledge.setCategory(request.getCategory());
        knowledge.setContent(request.getContent());
        return Result.success("添加成功", knowledgeService.addKnowledge(knowledge));
    }

    /**
     * 更新知识库
     *
     * @param id 知识库 ID
     * @param request 更新知识条目请求
     * @return 更新后的知识库对象
     */
    @Operation(summary = "更新知识库")
    @RequireRole
    @PutMapping("/{id}")
    public Result<Knowledge> updateKnowledge(
            @Parameter(description = "知识库 ID", required = true) @PathVariable Long id,
            @RequestBody KnowledgeUpsertDTO request) {
        Knowledge knowledge = new Knowledge();
        knowledge.setTitle(request.getTitle());
        knowledge.setCategory(request.getCategory());
        knowledge.setContent(request.getContent());
        return Result.success("更新成功", knowledgeService.updateKnowledge(id, knowledge));
    }

    /**
     * 删除知识库
     *
     * @param id 知识库 ID
     */
    @Operation(summary = "删除知识库")
    @RequireRole
    @DeleteMapping("/{id}")
    public Result<Void> deleteKnowledge(
            @Parameter(description = "知识库 ID", required = true) @PathVariable Long id) {
        knowledgeService.deleteKnowledge(id);
        return Result.success("删除成功");
    }

    // ==================== 搜索与向量同步 ====================

    /**
     * 获取知识库向量化状态统计
     *
     * @return 各向量化状态的数量分布
     */
    @Operation(summary = "获取向量化状态统计", description = "按 PENDING / PROCESSING / SUCCESS / FAILED 分组计数")
    @GetMapping("/vector-status")
    public Result<Map<String, Long>> getVectorStatusStats() {
        return Result.success(knowledgeService.getVectorStatusStats());
    }

    /**
     * 语义搜索，基于向量相似度检索指定来源
     *
     * @param query      搜索查询
     * @param topK       返回结果数量
     * @param sourceType 检索来源，"knowledge"（默认）或 "scamcase"
     * @param caseType   可选的案例类型过滤，仅 sourceType=scamcase 时生效
     * @return 语义搜索结果列表
     */
    @Operation(summary = "语义搜索", description = "基于向量相似度的语义搜索，可限定来源")
    @GetMapping("/search/semantic")
    public Result<List<Map<String, Object>>> semanticSearch(
            @Parameter(description = "搜索查询", required = true) @RequestParam String query,
            @Parameter(description = "返回结果数量") @RequestParam(defaultValue = "5") int topK,
            @Parameter(description = "检索来源：knowledge / scamcase")
            @RequestParam(defaultValue = "knowledge") String sourceType,
            @Parameter(description = "案例类型过滤，仅 sourceType=scamcase 时生效")
            @RequestParam(required = false) String caseType) {
        return Result.success(knowledgeService.semanticSearch(query, topK, sourceType, caseType));
    }

    /**
     * 补齐向量索引：只派发知识库与诈骗案例中缺失的索引，不清空、不重建已有索引
     *
     * @return 各来源本次派发的数量
     */
    @Operation(summary = "补齐向量索引", description = "仅补派缺失的索引，不清空重建；全量重建需清空 rag_chunk 后重启应用")
    @RequireRole
    @PostMapping("/sync-vector")
    public Result<Map<String, Integer>> syncVectorStore() {
        int knowledge = knowledgeService.syncPendingToVectorStore();
        int scamcase = scamCaseService.syncMissingToVectorStore();
        return Result.success(Map.of("knowledge", knowledge, "scamcase", scamcase));
    }

    // ==================== 文档上传 ====================

    /**
     * 上传文档，支持 PDF、Word、Markdown、Excel、TXT 等格式
     *
     * @param file 上传的文件
     * @param category 文档分类
     * @param title 文档标题
     * @return 创建的知识库对象
     */
    @Operation(summary = "上传文档", description = "支持 PDF、Word、Markdown、Excel、TXT 等格式")
    @RequireRole
    @PostMapping("/upload")
    public Result<Knowledge> uploadDocument(
            @Parameter(description = "上传的文件", required = true) @RequestParam("file") MultipartFile file,
            @Parameter(description = "文档分类") @RequestParam(value = "category", required = false) String category,
            @Parameter(description = "文档标题") @RequestParam(value = "title", required = false) String title) {
        return Result.success("文档上传成功", knowledgeService.uploadDocument(file, category, title));
    }

    /**
     * 批量上传文档
     *
     * @param files 上传的文件列表
     * @param category 文档分类
     * @return 批量上传结果
     */
    @Operation(summary = "批量上传文档")
    @RequireRole
    @PostMapping("/upload/batch")
    public Result<BatchUploadResultVO> uploadDocumentsBatch(
            @Parameter(description = "上传的文件列表", required = true) @RequestParam("files") MultipartFile[] files,
            @Parameter(description = "文档分类") @RequestParam(value = "category", required = false) String category) {
        BatchUploadResultVO batchResult = knowledgeService.uploadDocumentsBatch(files, category);
        String message;
        if (batchResult.getFailCount() == 0) {
            message = "全部上传成功";
        } else if (batchResult.getSuccessCount() == 0) {
            message = "全部上传失败";
        } else {
            message = "部分上传成功";
        }
        return Result.success(message, batchResult);
    }

    /**
     * 获取支持的文件类型
     *
     * @return 支持的文件类型及大小限制
     */
    @Operation(summary = "获取支持的文件类型")
    @GetMapping("/supported-types")
    public Result<Map<String, Object>> getSupportedTypes() {
        Map<String, Object> data = Map.of(
                "types", List.of(
                        Map.of("extension", ".pdf", "name", "PDF 文档", "description", "Portable Document Format"),
                        Map.of("extension", ".docx", "name", "Word 文档", "description", "Microsoft Word 2007+"),
                        Map.of("extension", ".doc", "name", "Word 文档", "description", "Microsoft Word 97-2003"),
                        Map.of("extension", ".md", "name", "Markdown 文档", "description", "Markdown 格式"),
                        Map.of("extension", ".markdown", "name", "Markdown 文档", "description", "Markdown 格式"),
                        Map.of("extension", ".txt", "name", "文本文件", "description", "纯文本格式"),
                        Map.of("extension", ".xlsx", "name", "Excel 工作簿", "description", "Microsoft Excel 2007+"),
                        Map.of("extension", ".xls", "name", "Excel 工作簿", "description", "Microsoft Excel 97-2003")
                ),
                "maxFileSize", MAX_FILE_SIZE,
                "maxFileSizeMB", MAX_FILE_SIZE / 1024 / 1024
        );
        return Result.success(data);
    }

    // ==================== 标签管理 ====================

    /**
     * 创建知识库分类标签
     *
     * @param request 创建标签请求
     * @return 创建成功的标签
     */
    @Operation(summary = "创建标签", description = "创建知识库分类标签")
    @RequireRole
    @PostMapping("/tags")
    public Result<KnowledgeTag> createTag(@RequestBody CreateTagDTO request) {
        return Result.success(knowledgeService.createTag(
                request.getName(), request.getColor(), request.getDescription()));
    }

    /**
     * 获取系统中所有知识库标签
     *
     * @return 标签列表
     */
    @Operation(summary = "获取所有标签", description = "获取系统中所有知识库标签")
    @GetMapping("/tags")
    public Result<List<KnowledgeTag>> getAllTags() {
        return Result.success(knowledgeService.getAllTags());
    }

    /**
     * 删除指定标签，同时解除与知识库的关联
     *
     * @param tagId 标签 ID
     */
    @Operation(summary = "删除标签", description = "删除指定标签，同时解除与知识库的关联")
    @RequireRole
    @DeleteMapping("/tags/{tagId}")
    public Result<Void> deleteTag(
            @Parameter(description = "标签 ID", required = true) @PathVariable Long tagId) {
        knowledgeService.deleteTag(tagId);
        return Result.success();
    }

    /**
     * 为知识库添加标签，建立关联关系
     *
     * @param knowledgeId 知识库 ID
     * @param tagId 标签 ID
     */
    @Operation(summary = "为知识库添加标签", description = "建立知识库与标签的关联关系")
    @RequireRole
    @PostMapping("/tags/knowledge/{knowledgeId}")
    public Result<Void> addTagToKnowledge(
            @Parameter(description = "知识库 ID", required = true) @PathVariable Long knowledgeId,
            @Parameter(description = "标签 ID", required = true) @RequestParam Long tagId) {
        knowledgeService.addTagToKnowledge(knowledgeId, tagId);
        return Result.success();
    }

    /**
     * 移除知识库标签，解除关联关系
     *
     * @param knowledgeId 知识库 ID
     * @param tagId 标签 ID
     */
    @Operation(summary = "移除知识库标签", description = "解除知识库与标签的关联关系")
    @RequireRole
    @DeleteMapping("/tags/knowledge/{knowledgeId}")
    public Result<Void> removeTagFromKnowledge(
            @Parameter(description = "知识库 ID", required = true) @PathVariable Long knowledgeId,
            @Parameter(description = "标签 ID", required = true) @RequestParam Long tagId) {
        knowledgeService.removeTagFromKnowledge(knowledgeId, tagId);
        return Result.success();
    }

    /**
     * 获取指定知识库关联的所有标签
     *
     * @param knowledgeId 知识库 ID
     * @return 标签列表
     */
    @Operation(summary = "获取知识库标签", description = "获取指定知识库关联的所有标签")
    @GetMapping("/tags/knowledge/{knowledgeId}")
    public Result<List<KnowledgeTag>> getTagsForKnowledge(
            @Parameter(description = "知识库 ID", required = true) @PathVariable Long knowledgeId) {
        return Result.success(knowledgeService.getTagsForKnowledge(knowledgeId));
    }

    // ==================== 版本控制 ====================

    /**
     * 获取知识库文档的所有版本记录
     *
     * @param knowledgeId 知识库 ID
     * @return 版本记录列表
     */
    @Operation(summary = "获取版本历史", description = "获取知识库文档的所有版本记录")
    @GetMapping("/versions/{knowledgeId}")
    public Result<List<KnowledgeVersion>> getVersionHistory(
            @Parameter(description = "知识库 ID", required = true) @PathVariable Long knowledgeId) {
        return Result.success(knowledgeService.getVersionHistory(knowledgeId));
    }

    /**
     * 回滚到指定版本，将知识库文档恢复到该版本内容
     *
     * @param versionId 版本 ID
     * @return 回滚到的版本
     */
    @Operation(summary = "回滚到指定版本", description = "将知识库文档恢复到指定版本")
    @RequireRole
    @PostMapping("/versions/{versionId}/rollback")
    public Result<KnowledgeVersion> rollbackToVersion(
            @Parameter(description = "版本 ID", required = true) @PathVariable Long versionId) {
        return Result.success(knowledgeService.rollbackToVersion(versionId));
    }

    // ==================== 审核流程 ====================

    /**
     * 提交审核，提交知识库内容变更申请进行审核
     *
     * @param request 提交审核请求
     * @param httpRequest HTTP 请求，用于取登录态用户
     * @return 创建的审核记录
     */
    @Operation(summary = "提交审核", description = "提交知识库内容变更申请进行审核")
    @PostMapping("/audit/submit")
    public Result<KnowledgeAudit> submitForAudit(@RequestBody AuditSubmitDTO request,
                                                  HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute(AuthInterceptor.USER_ID_ATTRIBUTE);
        return Result.success(knowledgeService.submitForAudit(
                request.getKnowledgeId(),
                request.getTitle(),
                request.getContent(),
                request.getCategory(),
                userId));
    }

    /**
     * 获取待审核列表
     *
     * @return 待审核的知识库变更申请列表
     */
    @Operation(summary = "获取待审核列表", description = "获取所有待审核的知识库变更申请")
    @RequireRole
    @GetMapping("/audit/pending")
    public Result<List<KnowledgeAudit>> getPendingAudits() {
        return Result.success(knowledgeService.getPendingAudits());
    }

    /**
     * 审核通过，批准知识库变更申请
     *
     * @param auditId 审核 ID
     * @param comment 审核意见
     * @param httpRequest HTTP 请求，用于取登录态审核人
     * @return 更新后的审核记录
     */
    @Operation(summary = "审核通过", description = "批准知识库变更申请")
    @RequireRole
    @PostMapping("/audit/{auditId}/approve")
    public Result<KnowledgeAudit> approveAudit(
            @Parameter(description = "审核 ID", required = true) @PathVariable Long auditId,
            @Parameter(description = "审核意见") @RequestParam(required = false) String comment,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute(AuthInterceptor.USER_ID_ATTRIBUTE);
        return Result.success(knowledgeService.approveAudit(auditId, userId, comment));
    }

    /**
     * 审核拒绝，拒绝知识库变更申请
     *
     * @param auditId 审核 ID
     * @param comment 拒绝理由
     * @param httpRequest HTTP 请求，用于取登录态审核人
     * @return 更新后的审核记录
     */
    @Operation(summary = "审核拒绝", description = "拒绝知识库变更申请")
    @RequireRole
    @PostMapping("/audit/{auditId}/reject")
    public Result<KnowledgeAudit> rejectAudit(
            @Parameter(description = "审核 ID", required = true) @PathVariable Long auditId,
            @Parameter(description = "拒绝理由") @RequestParam(required = false) String comment,
            HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute(AuthInterceptor.USER_ID_ATTRIBUTE);
        return Result.success(knowledgeService.rejectAudit(auditId, userId, comment));
    }
}
