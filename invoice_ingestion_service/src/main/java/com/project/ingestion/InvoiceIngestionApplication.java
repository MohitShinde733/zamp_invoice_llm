package com.project.ingestion;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.project")
public class InvoiceIngestionApplication {
    public static void main(String[] args) {
        SpringApplication.run(InvoiceIngestionApplication.class, args);
    }
}
