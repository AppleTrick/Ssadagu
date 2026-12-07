package com.twotwo.ssadagu.global.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class S3Service {

    private final S3Client s3Client;

    @Value("${spring.cloud.aws.s3.bucket}")
    private String bucket;

    @Value("${spring.cloud.aws.region.static}")
    private String region;

    @Value("${s3.public.base-url}")
    private String publicBaseUrl;

    /**
     * 이미지를 S3(MinIO)에 업로드하고 퍼블릭 URL을 반환합니다.
     */
    public String uploadImage(MultipartFile file) {
        String extension = validateImage(file);
        String fileName = UUID.randomUUID() + extension;
        try (InputStream is = file.getInputStream()) {
            PutObjectRequest putObjectRequest = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(fileName)
                    .contentType(CONTENT_TYPES.get(extension))
                    .build();

            s3Client.putObject(putObjectRequest, RequestBody.fromInputStream(is, file.getSize()));

            // MinIO 공개 경로(path-style): {publicBaseUrl}/{bucket}/{fileName}
            return String.format("%s/%s/%s", publicBaseUrl, bucket, fileName);
        } catch (IOException e) {
            log.error("파일 업로드 중 오류 발생: {}", e.getMessage());
            throw new RuntimeException("파일 업로드에 실패했습니다.");
        }
    }

    /**
     * S3에서 이미지를 삭제합니다.
     */
    public void deleteImage(String imageUrl) {
        String fileName = extractFileName(imageUrl);
        DeleteObjectRequest deleteObjectRequest = DeleteObjectRequest.builder()
                .bucket(bucket)
                .key(fileName)
                .build();
        s3Client.deleteObject(deleteObjectRequest);
    }

    /** 허용 확장자와 저장할 때 붙일 Content-Type. 클라이언트가 보낸 Content-Type은 믿지 않는다. */
    private static final Map<String, String> CONTENT_TYPES = Map.of(
            ".jpg", "image/jpeg", ".jpeg", "image/jpeg", ".png", "image/png",
            ".gif", "image/gif", ".webp", "image/webp", ".heic", "image/heic");

    /**
     * 이미지인지 확인하고 소문자 확장자를 돌려준다.
     * 예전에는 확장자만 떼어 그대로 저장해서 .html, .svg 같은 파일도 공개 버킷에 올라갔다
     * (같은 도메인에서 열리면 스크립트가 실행될 수 있다).
     * 확장자 목록과 파일 앞부분의 형식 표시(매직 넘버)를 둘 다 본다.
     */
    String validateImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("빈 파일입니다.");
        }
        String name = file.getOriginalFilename();
        int dot = name == null ? -1 : name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot).toLowerCase(Locale.ROOT);
        if (!CONTENT_TYPES.containsKey(extension)) {
            throw new IllegalArgumentException("이미지 파일(jpg, png, gif, webp, heic)만 올릴 수 있습니다.");
        }
        byte[] head = new byte[12];
        int read;
        try (InputStream is = file.getInputStream()) {
            read = is.readNBytes(head, 0, head.length);
        } catch (IOException e) {
            throw new IllegalArgumentException("파일을 읽을 수 없습니다.");
        }
        if (!looksLikeImage(head, read)) {
            throw new IllegalArgumentException("이미지 파일이 아닙니다.");
        }
        return extension;
    }

    static boolean looksLikeImage(byte[] h, int n) {
        if (n >= 3 && (h[0] & 0xFF) == 0xFF && (h[1] & 0xFF) == 0xD8 && (h[2] & 0xFF) == 0xFF) return true; // JPEG
        if (n >= 8 && (h[0] & 0xFF) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') return true;       // PNG
        if (n >= 6 && h[0] == 'G' && h[1] == 'I' && h[2] == 'F' && h[3] == '8') return true;                  // GIF
        if (n >= 12 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P') return true;                   // WEBP
        return n >= 12 && h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p';                           // HEIC 등 ISO BMFF
    }

    private String extractFileName(String imageUrl) {
        return imageUrl.substring(imageUrl.lastIndexOf("/") + 1);
    }
}
