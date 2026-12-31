# Invoice Ingestion & PO Verification Backend

Synchronous Spring Boot backend that uploads an invoice, extracts fields via LLM (OpenRouter), validates against PO rules in PostgreSQL, and returns a decision (`APPROVED` / `MANUAL_LOOKUP` / `FAILED`).

## Prerequisites
- Java 17+ (or 21)
- Maven 3.9+
- Docker + Docker Compose
- OpenRouter API key (`OPENROUTER_API_KEY`)

## 1. Configure environment
Create a `.env` (or export vars) in project root:

```bash
export OPENROUTER_API_KEY=your_openrouter_key
export SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/invoice_db
export SPRING_DATASOURCE_USERNAME=postgres
export SPRING_DATASOURCE_PASSWORD=postgres
```

## 2. Start PostgreSQL
```bash
docker compose up -d
```

This starts `postgres:16-alpine` (from `docker-compose.yml`).

## 3. Run backend
```bash
mvn clean install
mvn -pl invoice_ingestion_service spring-boot:run
```

App runs at: `http://localhost:8080`

## 4. Swagger (API docs)
- Swagger UI: `http://localhost:8080/swagger-ui/index.html`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`

## 5. Quick API flow
1. Create PO (JSON):
```bash
curl -X POST http://localhost:8080/api/v1/purchase-orders \
  -H "Content-Type: application/json" \
  -d '{"poNumber":"PO-90042","vendorCode":"VEND-102","currency":"INR","totalAmount":1180.00,"status":"OPEN","items":[{"productCode":"SKU-441","description":"Widget A","qty":10,"remainingQty":10,"unitPrice":100,"amount":1000,"taxAmount":180,"totalAmount":1180}]}'
```

2. Upload invoice (PDF/image):
```bash
curl -X POST http://localhost:8080/api/v1/invoices/upload \
  -F "file=@/path/to/invoice.pdf"
```

3. Get invoice details:
```bash
curl http://localhost:8080/api/v1/invoices/{invoiceId}
```

## Notes
- Processing is synchronous (upload API may take several seconds).
- Uploaded files are stored locally via `ObjectStoragePort` (default `./uploads`).
- No Kafka/Redis/async worker in this version.
