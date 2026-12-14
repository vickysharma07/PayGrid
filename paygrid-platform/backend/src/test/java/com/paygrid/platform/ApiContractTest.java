package com.paygrid.platform;

import static org.junit.jupiter.api.Assertions.*;

import com.paygrid.kit.Json;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class ApiContractTest {
    /** The published OpenAPI document must list exactly the routes the server answers. */
    @Test
    void openApiMatchesTheServedRoutes() throws Exception {
        PlatformApp app = new PlatformApp(null, k -> null);
        try {
            Set<String> served = new TreeSet<>(app.router().routes());
            Set<String> documented = new TreeSet<>();
            try (var in = ApiContractTest.class.getResourceAsStream("/openapi.json")) {
                Map<String, Object> doc = Json.read(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                ((Map<?, ?>) doc.get("paths")).forEach((path, ops) ->
                        ((Map<?, ?>) ops).keySet().forEach(method -> documented.add(method.toString().toUpperCase() + " " + path)));
            }
            assertEquals(served, documented);
        } finally {
            app.stop();
        }
    }

    @Test
    void csvCellsCannotRunAsSpreadsheetFormulas() {
        assertEquals("'=HYPERLINK(\"x\")".replace("\"", "\"\""), PlatformApp.csvCell("=HYPERLINK(\"x\")").replaceAll("^\"|\"$", ""));
        for (String evil : new String[] {"=1+1", "+1", "-1", "@SUM(A1)", "\t=1"})
            assertTrue(PlatformApp.csvCell(evil).startsWith("'") || PlatformApp.csvCell(evil).startsWith("\"'"), evil);
        assertEquals("", PlatformApp.csvCell(null));
        assertEquals("plain", PlatformApp.csvCell("plain"));
        assertEquals("\"a,b\"", PlatformApp.csvCell("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", PlatformApp.csvCell("say \"hi\""));
    }
}
