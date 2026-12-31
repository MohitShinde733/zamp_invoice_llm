package com.project.common.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

@Component
public class LocalFilesystemStorageAdapter implements ObjectStoragePort {

    private final Path basePath;

    public LocalFilesystemStorageAdapter(@Value("${app.storage.local.base-path:./uploads}") String basePath) {
        this.basePath = Path.of(basePath).toAbsolutePath().normalize();
    }

    @Override
    public String store(String filename, InputStream inputStream, long size) throws IOException {
        Files.createDirectories(basePath);
        String safeName = (filename == null || filename.isBlank()) ? "file" : filename.replaceAll("[^a-zA-Z0-9._-]", "_");
        String storedName = UUID.randomUUID() + "_" + safeName;
        Path target = basePath.resolve(storedName);
        Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
        return target.toString();
    }

    @Override
    public InputStream read(String storageUri) throws IOException {
        return Files.newInputStream(Path.of(storageUri));
    }
}
