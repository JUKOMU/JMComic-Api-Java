package io.github.jukomu.jmcomic.core.crypto;

import io.github.jukomu.jmcomic.api.exception.JmComicException;
import io.github.jukomu.jmcomic.api.exception.ResponseException;
import io.github.jukomu.jmcomic.api.model.JmImage;
import io.github.jukomu.jmcomic.core.constant.JmConstants;
import io.github.jukomu.jmcomic.core.image.spi.ImageProcessor;

import java.nio.charset.StandardCharsets;
import java.util.ServiceLoader;

/**
 * @author JUKOMU
 * @Description: 内部工具类，负责处理JMComic的图片加解密逻辑
 * @Project: jmcomic-api-java
 * @Date: 2025/10/28
 */
public final class JmImageTool {
    // 仅在需要重组图片时加载平台实现，直接下载和 GIF 不依赖图形库。
    private static final class ProcessorHolder {
        private static final ImageProcessor INSTANCE = loadFirstImageProcessor();
    }

    private JmImageTool() {
    }

    private static ImageProcessor loadFirstImageProcessor() {
        ServiceLoader<ImageProcessor> loader = ServiceLoader.load(ImageProcessor.class);
        for (ImageProcessor spi : loader) {
            return spi;
        }
        try {
            Class<?> clazz = Class.forName("io.github.jukomu.jmcomic.core.image.AwtImageProcessor");
            return (ImageProcessor) clazz.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            throw new RuntimeException("当前环境不支持 AWT，且未导入 Android Support 模块！", e);
        }
    }

    /**
     * 按文件头识别 JPEG、PNG、GIF 和 WebP，避免将 HTTP 200 的错误页当作图片。
     * CDN 可能为同一扩展名返回不同格式，校验时不依赖文件名或 Content-Type。
     *
     * @return 未经转换的响应数据
     * @throws ResponseException 响应为空或没有可识别的图片文件头
     */
    public static byte[] requireImageData(byte[] data) {
        if (data.length == 0) {
            throw new ResponseException("Empty image response");
        }
        // ISO-8859-1 逐字节映射，只读取识别 WebP 所需的前 12 字节。
        if (data.length > 12) {
            String header = new String(data, 0, 12, StandardCharsets.ISO_8859_1);
            if (header.startsWith("\u00ff\u00d8\u00ff")
                    || header.startsWith("\u0089PNG\r\n\u001a\n")
                    || header.startsWith("GIF87a") || header.startsWith("GIF89a")
                    || (header.startsWith("RIFF") && header.startsWith("WEBP", 8))) {
                return data;
            }
        }
        throw new ResponseException("Unrecognized image header");
    }

    /**
     * 校验图片数据并按章节元数据进行重组。GIF 保留原始动画数据。
     *
     * @param imageData 原始的、未解密的图片字节数组
     * @param image     包含解密所需元数据的 JmImage 对象
     * @return 解密（重组）后的图片字节数组
     */
    public static byte[] decryptImage(byte[] imageData, JmImage image) {
        requireImageData(imageData);
        if (image.isGif()) {
            return imageData;
        }
        byte[] result = ProcessorHolder.INSTANCE.decryptImage(imageData, image);
        if (result.length == 0) {
            throw new JmComicException("Image processor returned empty data for " + image.getTag());
        }
        return result;
    }

    /**
     * 根据 scrambleId, photoId, 和图片文件名计算图片被切割的块数
     *
     * @param scrambleId            本子的 scramble ID
     * @param photoId               章节的 ID (在Python代码中被称为 aid)
     * @param filenameWithoutSuffix 不带后缀的文件名
     * @return 分割数 (如果无需分割则为0)
     */
    public static int calculateNumSegments(long scrambleId, long photoId, String filenameWithoutSuffix) {
        if (photoId < scrambleId) {
            return 0;
        }

        if (photoId < JmConstants.SCRAMBLE_268850) {
            return 10;
        }

        int x = (photoId < JmConstants.SCRAMBLE_421926) ? 10 : 8;
        String s = photoId + filenameWithoutSuffix;
        String md5 = JmCryptoTool.md5Hex(s);

        // 获取MD5哈希值的最后一个字符的ASCII码
        char lastChar = md5.charAt(md5.length() - 1);
        int num = lastChar;

        num %= x;
        num = num * 2 + 2;

        return num;
    }

    /**
     * 从文件名中提取图片格式，用于 ImageIO.write
     *
     * @param filename 包含后缀的文件名
     * @return 图片格式字符串 (例如 "jpg", "png")
     */
    public static String getFormatName(String filename) {
        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex == -1 || dotIndex == filename.length() - 1) {
            return "jpeg"; // 默认返回jpeg
        }
        return filename.substring(dotIndex + 1).toLowerCase();
    }
}
