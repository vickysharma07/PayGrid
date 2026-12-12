package com.paygrid.platform;

import com.paygrid.kit.Json;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;

/** HTTP adapter for the virtual banks. Anything it cannot prove is reported as UNKNOWN. */
final class BankClient {
    enum Outcome { SUCCEEDED, DECLINED, VOIDED, NOT_PROCESSED, NOT_FOUND, UNKNOWN }

    record Result(Outcome outcome, String code, long amount, String currency) {
        static Result of(Outcome o, String code) { return new Result(o, code, 0, null); }
    }

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2)).build();
    private final Map<String, String> urls;
    private final String serviceKey;
    private final Duration timeout;

    BankClient(Map<String, String> urls, String serviceKey, Duration timeout) {
        this.urls = urls;
        this.serviceKey = serviceKey;
        this.timeout = timeout;
    }

    Result transfer(String provider, String reference, String account, String approvalCode, long amount, String currency) {
        return call(provider, "POST", "/internal/transfers", Json.map("reference", reference, "account_number", account,
                "approval_code", approvalCode, "amount_minor", amount, "currency", currency));
    }

    Result refund(String provider, String reference, String original, long amount, String currency) {
        return call(provider, "POST", "/internal/refunds", Json.map("reference", reference, "original_reference", original,
                "amount_minor", amount, "currency", currency));
    }

    Result status(String provider, String reference) {
        return call(provider, "GET", "/internal/operations/" + reference, null);
    }

    /** Fences the reference at the bank: after VOIDED, no debit can ever happen under it. */
    Result voidReference(String provider, String reference) {
        return call(provider, "POST", "/internal/operations/" + reference + "/void", Map.of());
    }

    private Result call(String provider, String method, String path, Object body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(urls.get(provider) + path))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("X-Service-Key", serviceKey)
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofString(Json.write(body)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                Map<String, Object> op = Json.read(response.body());
                return new Result(Outcome.valueOf((String) op.get("outcome")), (String) op.get("decline_code"),
                        ((Number) op.get("amount_minor")).longValue(), (String) op.get("currency"));
            }
            String error = response.body().contains("\"not_processed\"") ? "not_processed" : "http_" + response.statusCode();
            if (response.statusCode() == 503 && error.equals("not_processed")) return Result.of(Outcome.NOT_PROCESSED, error);
            if (response.statusCode() == 404 && method.equals("GET")) return Result.of(Outcome.NOT_FOUND, error);
            return Result.of(Outcome.UNKNOWN, error);
        } catch (ConnectException | HttpConnectTimeoutException e) {
            return Result.of(Outcome.NOT_PROCESSED, "connection_failed"); // request never left this host
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.of(Outcome.UNKNOWN, "interrupted");
        } catch (Exception e) {
            return Result.of(Outcome.UNKNOWN, e.getClass().getSimpleName());
        }
    }
}
