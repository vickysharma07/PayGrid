package com.paygrid.kit;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;

public final class Json {
    private static final ObjectMapper M = new ObjectMapper();
    private Json() {}

    public static String write(Object o) {
        try { return M.writeValueAsString(o); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    public static Map<String, Object> read(String s) {
        if (s == null || s.isBlank()) return new LinkedHashMap<>();
        try {
            Map<String, Object> m = M.readValue(s, new TypeReference<LinkedHashMap<String, Object>>() {});
            return m == null ? new LinkedHashMap<>() : m;
        } catch (Exception e) {
            throw new ApiException(400, "invalid_json", "Request body must be a JSON object");
        }
    }

    /** Ordered map builder: Json.map("a", 1, "b", 2). Null values are allowed. */
    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
