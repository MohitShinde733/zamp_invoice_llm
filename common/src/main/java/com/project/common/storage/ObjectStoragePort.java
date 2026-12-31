package com.project.common.storage;

import java.io.IOException;
import java.io.InputStream;

public interface ObjectStoragePort {
    String store(String filename, InputStream inputStream, long size) throws IOException;
    InputStream read(String storageUri) throws IOException;
}
