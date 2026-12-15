package com.aimodlocalizer.scanner.model;

/**
 * 扫描过程中遇到的非致命问题（IO 失败、JSON 非法、非 UTF-8、非字符串叶子值、根路径不可读等）。
 * 所有问题都收集到结果里，不会中断整个扫描。
 *
 * @param modId     所属 Mod 的 id
 * @param namespace 涉及的命名空间；与命名空间无关时为 {@code null}
 * @param path      相关资源路径（通常是相对根的 {@code assets/<ns>/lang/en_us.json}，或根路径展示串）；无路径时为 {@code null}
 * @param message   人类可读的问题描述
 */
public record ScanIssue(String modId, String namespace, String path, String message) {
}
