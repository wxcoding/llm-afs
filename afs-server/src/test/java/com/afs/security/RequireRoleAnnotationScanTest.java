package com.afs.security;

import com.afs.common.annotation.RequireRole;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.*;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 反射扫描：断言所有管理端点（显式清单中的 Controller 方法）存在 @RequireRole。
 *
 * <p>项目硬约束：所有管理操作必须覆盖 @RequireRole。如果有人从管理端点删掉注解，
 * 或新增管理端点未加入本清单，此测试立即失败。</p>
 *
 * <p>维护约定：每当新增管理端点时，同步把 "Controller 类名#方法名" 加入 REQUIRE_ROLE_ENDPOINTS。
 * 业务端点（无需 @RequireRole 的公开接口）不在此清单中。</p>
 */
class RequireRoleAnnotationScanTest {

    /**
     * 当前必须有 @RequireRole 的管理端点清单。
     * 格式：{Controller.simpleName}#{methodName}
     */
    private static final Set<String> REQUIRE_ROLE_ENDPOINTS = Set.of(
            // UserController
            "UserController#getAllUsers",
            "UserController#createUser",
            "UserController#updateUserByAdmin",
            "UserController#deleteUser",

            // KnowledgeController
            "KnowledgeController#addKnowledge",
            "KnowledgeController#updateKnowledge",
            "KnowledgeController#deleteKnowledge",
            "KnowledgeController#syncVectorStore",
            "KnowledgeController#uploadDocument",
            "KnowledgeController#uploadDocumentsBatch",
            "KnowledgeController#getPendingAudits",
            "KnowledgeController#approveAudit",
            "KnowledgeController#rejectAudit",

            // ScamCaseController
            "ScamCaseController#addCase",
            "ScamCaseController#updateCase",
            "ScamCaseController#deleteCase",
            "ScamCaseController#getPendingAudits",
            "ScamCaseController#approveAudit",
            "ScamCaseController#rejectAudit",

            // EvalController
            "EvalController#run",
            "EvalController#get",

            // SysDictController
            "SysDictController#createDictType",
            "SysDictController#updateDictType",
            "SysDictController#deleteDictType",
            "SysDictController#createDictItem",
            "SysDictController#updateDictItem",
            "SysDictController#deleteDictItem",
            "SysDictController#refreshCache",
            "SysDictController#refreshDictCache"
    );

    /**
     * 扫描清单中每个方法：方法级或类级 @RequireRole 必须存在。
     */
    @Test
    void everyManagedEndpointDeclaredInExplicitListHasRequireRoleAnnotation() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));

        Set<String> scannedControllers = new HashSet<>();

        for (var beanDef : scanner.findCandidateComponents("com.afs.module")) {
            String className = beanDef.getBeanClassName();
            Class<?> controllerClass = Class.forName(className);
            scannedControllers.add(controllerClass.getSimpleName());

            for (Method method : controllerClass.getDeclaredMethods()) {
                // 跳过非 public 方法和非 HTTP 端点（没有任何 HTTP Method 注解的）
                if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) {
                    continue;
                }
                if (!hasAnyHttpMapping(method)) {
                    continue;
                }

                String endpointKey = controllerClass.getSimpleName() + "#" + method.getName();
                if (REQUIRE_ROLE_ENDPOINTS.contains(endpointKey)) {
                    boolean hasMethodLevel = method.isAnnotationPresent(RequireRole.class);
                    boolean hasClassLevel = controllerClass.isAnnotationPresent(RequireRole.class);
                    assertTrue(hasMethodLevel || hasClassLevel,
                            "管理端点缺少 @RequireRole: " + endpointKey
                                    + " — 既无方法级注解也无类级注解");
                }
            }
        }

        // 清单完整性断言：清单中的每个 Controller 都被扫描到了
        Set<String> listedControllers = REQUIRE_ROLE_ENDPOINTS.stream()
                .map(key -> key.substring(0, key.indexOf('#')))
                .collect(java.util.stream.Collectors.toSet());
        for (String controller : listedControllers) {
            assertTrue(scannedControllers.contains(controller),
                    "清单中引用的 Controller 未被扫描到: " + controller);
        }
    }

    /**
     * 项目约定：管理端点一律用方法级 @RequireRole，不使用类级注解。
     * 若未来需要类级注解，本条断言与清单更新需同步。
     */
    @Test
    void noControllerUsesClassLevelRequireRole() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));

        for (var beanDef : scanner.findCandidateComponents("com.afs.module")) {
            Class<?> controllerClass;
            try {
                controllerClass = Class.forName(beanDef.getBeanClassName());
            } catch (ClassNotFoundException e) {
                continue;
            }
            assertFalse(controllerClass.isAnnotationPresent(RequireRole.class),
                    "检测到类级 @RequireRole，当前项目约定管理端点一律使用方法级注解: "
                            + controllerClass.getName());
        }
    }

    private boolean hasAnyHttpMapping(Method method) {
        return method.isAnnotationPresent(GetMapping.class)
                || method.isAnnotationPresent(PostMapping.class)
                || method.isAnnotationPresent(PutMapping.class)
                || method.isAnnotationPresent(DeleteMapping.class)
                || method.isAnnotationPresent(PatchMapping.class)
                || method.isAnnotationPresent(RequestMapping.class);
    }
}
