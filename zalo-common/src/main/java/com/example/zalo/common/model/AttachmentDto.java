package com.example.zalo.common.model;

/** Public file metadata. The server's storage key is never sent to clients. */
public record AttachmentDto(String fileName, long sizeBytes, String sha256, AttachmentKind kind) {
    public AttachmentDto {
        if (kind == null) kind = AttachmentKind.FILE;
    }

    public AttachmentDto(String fileName, long sizeBytes, String sha256) {
        this(fileName, sizeBytes, sha256, AttachmentKind.FILE);
    }
}
