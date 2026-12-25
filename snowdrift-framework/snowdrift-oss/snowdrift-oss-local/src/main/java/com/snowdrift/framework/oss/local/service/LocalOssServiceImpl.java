package com.snowdrift.framework.oss.local.service;

import com.snowdrift.framework.oss.core.AbstractOssService;
import com.snowdrift.framework.oss.dto.OssConfigDTO;
import com.snowdrift.framework.oss.dto.OssResult;
import com.snowdrift.framework.oss.dto.OssUploadRequest;
import com.snowdrift.framework.oss.exception.OssException;
import com.snowdrift.framework.oss.util.OssUrlBuilder;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.lang.NonNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;

/**
 * 本地存储 OSS Service 实现
 *
 * @author gaoyzelov
 * @date 2026/5/9
 * @description 基于本地文件系统的 OSS 实现，适用于开发环境和小型项目
 * @since 1.0.0
 */
@Slf4j
public class LocalOssServiceImpl extends AbstractOssService {

    /**
     * 存储根目录
     */
    private final Path storageRoot;

    /**
     * 构造函数
     * <p>
     * 初始化本地存储 OSS Service
     * 会验证 endpoint 配置并创建存储根目录（如果不存在）
     *
     * @param config OSS 配置信息，包含 endpoint、domain、pathPrefix 等
     * @throws OssException 当 endpoint 为空或目录创建失败时抛出
     */
    public LocalOssServiceImpl(@NonNull OssConfigDTO config) {
        super(config);
        String endpoint = config.getEndpoint();

        if (StringUtils.isBlank(endpoint)) {
            throw new OssException("OSS 本地端点不能为空");
        }

        this.storageRoot = Paths.get(endpoint).toAbsolutePath().normalize();
        initializeStorageDirectory();
    }

    /**
     * 初始化存储目录
     * <p>
     * 检查存储根目录是否存在，如果不存在则创建
     * 创建失败会抛出异常
     *
     * @throws OssException 当目录创建失败时抛出
     */
    private void initializeStorageDirectory() {
        try {
            if (!Files.exists(storageRoot)) {
                Files.createDirectories(storageRoot);
                log.info("创建本地存储目录: {}", storageRoot);
            }
        } catch (IOException e) {
            throw new OssException("OSS 本地目录创建失败", e);
        }
    }

    /**
     * 解析并校验目标路径
     * <p>
     * 词法归一化（{@link Path#normalize()} 加前缀包含判断）只能挡住 {@code ..} 与绝对路径。
     * 由于 {@code Files.copy} / {@code Files.newInputStream} / {@code Files.delete} 默认跟随符号链接，
     * 存储根内预置的软链仍可让读写删逃逸出根目录，因此这里再沿路径逐级检查，任一级为符号链接即拒绝。
     * </p>
     * <p>
     * 不检查 {@code storageRoot} 自身，以便保留"存储根是指向大盘的软链"这类正常部署方式。
     * </p>
     *
     * @param objectKey 对象键
     * @return 校验通过的路径
     * @throws OssException 路径越界或路径中存在符号链接时抛出
     */
    private Path resolveSecure(String objectKey) {
        Path target = resolveObjectPath(normalizeObjectKey(objectKey));
        Path cursor = storageRoot;
        for (Path segment : storageRoot.relativize(target)) {
            cursor = cursor.resolve(segment);
            if (Files.isSymbolicLink(cursor)) {
                throw new OssException("OSS 本地文件路径越界（路径中存在符号链接）: " + segment);
            }
        }
        return target;
    }

    private Path resolveObjectPath(String normalizedKey) {
        Path target = storageRoot.resolve(normalizedKey).normalize();
        if (target.equals(storageRoot) || !target.startsWith(storageRoot)) {
            throw new OssException("OSS 本地文件路径越界");
        }
        return target;
    }

    /**
     * 上传文件到本地存储
     * <p>
     * 将文件流保存到本地文件系统，支持自动创建父目录
     * 上传成功后返回文件信息，包括 objectKey、访问 URL、文件大小等
     *
     * @param request 上传请求，包含文件流、objectKey、contentType 等信息
     * @return 上传结果，包含 objectKey、URL、文件大小等信息
     * @throws OssException 当请求为空、文件流为空、未配置 domain 或保存失败时抛出
     */
    @Override
    public OssResult upload(@NonNull OssUploadRequest request) {
        request.validate();
        if (StringUtils.isBlank(config.getDomain())) {
            throw new OssException("OSS 本地文件上传失败，缺少域名配置");
        }
        String objectKey = buildObjectKey(request.getObjectKey());
        Path staging = null;
        try {
            Path targetPath;
            long fileSize;
            try (InputStream inputStream = request.getInputStream()) {
                targetPath = resolveSecure(objectKey);
                Files.createDirectories(targetPath.getParent());
                // 同目录暂存，输入流成功关闭后才发布正式文件。
                staging = Files.createFile(targetPath.resolveSibling("." + java.util.UUID.randomUUID() + ".part"));
                try (var output = Files.newOutputStream(staging)) {
                    fileSize = inputStream.transferTo(output);
                }
            }
            OssResult result = OssResult.builder()
                    .objectKey(objectKey)
                    .url(getUrl(objectKey, null))
                    .size(fileSize)
                    .build();

            Files.move(staging, targetPath);
            staging = null;
            log.debug("OSS 本地文件上传成功: objectKey={}, size={}", objectKey, fileSize);
            return result;
        } catch (IOException e) {
            throw ossError("OSS 本地上传失败", storageRoot.toString(), objectKey, e);
        } finally {
            if (staging != null) {
                try {
                    Files.deleteIfExists(staging);
                } catch (IOException e) {
                    log.warn("清理本地上传暂存文件失败: {}", staging, e);
                }
            }
        }
    }

    /**
     * 从本地存储下载文件
     * <p>
     * 根据 objectKey 从本地文件系统读取文件，返回文件输入流
     * 调用方需要负责关闭输入流
     *
     * @param objectKey 对象键，文件标识
     * @return 文件输入流，调用方需要负责关闭
     * @throws OssException 当文件不存在或读取失败时抛出
     */
    @Override
    public InputStream download(@NonNull String objectKey) {
        Path resolved = resolveSecure(objectKey);
        if (!Files.exists(resolved)) {
            throw new OssException("OSS 本地文件未找到");
        }

        try {
            return Files.newInputStream(resolved);
        } catch (IOException e) {
            throw ossError("OSS 本地下载失败", storageRoot.toString(), objectKey, e);
        }
    }

    /**
     * 从本地存储删除文件
     * <p>
     * 根据 objectKey 从本地文件系统删除文件
     * 如果文件不存在，不会抛出异常
     *
     * @param objectKey 对象键，要删除的文件标识
     * @throws OssException 当删除失败时抛出
     */
    @Override
    public void delete(@NonNull String objectKey) {
        Path resolved = resolveSecure(objectKey);

        try {
            if (Files.exists(resolved)) {
                Files.delete(resolved);
                log.debug("OSS 本地文件删除成功: objectKey={}", objectKey);
            }
        } catch (IOException e) {
            throw ossError("OSS 本地删除失败", storageRoot.toString(), objectKey, e);
        }
    }

    /**
     * 判断本地文件是否存在
     * <p>
     * 检查指定 objectKey 的文件是否存在于本地文件系统中
     *
     * @param objectKey 对象键，要检查的文件标识
     * @return true 如果文件存在，false 如果文件不存在
     */
    @Override
    public boolean exists(@NonNull String objectKey) {
        Path resolved = resolveSecure(objectKey);
        try {
            return Files.exists(resolved);
        } catch (Exception e) {
            throw ossError("OSS 本地文件存在检查失败", storageRoot.toString(), objectKey, e);
        }
    }

    /**
     * 获取文件访问 URL
     * <p>
     * 根据 objectKey 生成文件的访问 URL
     * 必须配置 domain，返回 HTTP 访问 URL（需要通过静态资源映射访问）
     * 未配置 domain 时抛出 {@link OssException}
     *
     * @param objectKey 对象键，已经是完整路径（包含 path-prefix）
     * @param expiry    URL 有效期，本地存储不支持签名 URL，此参数忽略
     * @return 文件访问 URL
     * @throws OssException 当 objectKey 越界或未配置 domain 时抛出
     */
    @Override
    public String getUrl(String objectKey, Duration expiry) {
        // 本方法不访问文件系统，仅做词法校验；符号链接校验在 download / delete / exists 中进行
        String normalized = normalizeObjectKey(objectKey);
        resolveObjectPath(normalized);
        if (StringUtils.isBlank(config.getDomain())) {
            throw new OssException("OSS 本地文件访问 URL 生成失败，缺少域名配置");
        }
        // 传 normalized 而非原始 objectKey：后者可能以 / 开头，会拼出 "domain//key" 这样的双斜杠 URL
        return OssUrlBuilder.buildUrl(config.getDomain(), normalized);
    }

    /**
     * 关闭本地存储 OSS 客户端
     * <p>
     * 本地存储基于文件系统，无需释放连接池等资源
     * 该方法在应用关闭时由 OssStrategyFactory 统一调用
     * 此处仅做日志记录，便于追踪资源生命周期
     */
    @Override
    public void close() {
        log.info("OSS 本地存储无需关闭: configKey={}, endpoint={}", config.getConfigKey(), storageRoot);
    }
}
