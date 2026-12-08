package com.afs.module.monitor.controller;

import com.afs.common.Result;
import com.afs.common.annotation.RequireRole;
import com.afs.module.monitor.service.MetricsSnapshotService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 运行指标快照控制器
 *
 * 直接从应用内存读取 Micrometer 指标，返回自启动以来累计的运行快照，
 * 不依赖 Prometheus / Grafana。仅管理员可访问。
 *
 * @author guanwx
 */
@Tag(name = "运行监控", description = "应用内存指标快照，仅管理员可用")
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/monitor")
public class MetricsSnapshotController {

    /** 指标快照服务 */
    private final MetricsSnapshotService metricsSnapshotService;

    /**
     * 获取运行指标快照。
     *
     * @return 分组后的指标快照
     */
    @Operation(summary = "获取运行指标快照", description = "读取应用内存指标，口径为自启动以来累计")
    @RequireRole
    @GetMapping("/metrics")
    public Result<Map<String, Object>> getMetrics() {
        return Result.success(metricsSnapshotService.getSnapshot());
    }
}
