package com.paygrid.kit;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Adapts servlet requests (Spring Boot's embedded Tomcat) to the Router. */
public final class KitServlet extends HttpServlet {
    private final transient Router router;
    public KitServlet(Router router) { this.router = router; }

    @Override
    protected void service(HttpServletRequest in, HttpServletResponse out) throws IOException {
        Map<String, String> headers = new HashMap<>();
        for (String name : Collections.list(in.getHeaderNames())) headers.put(name.toLowerCase(), in.getHeader(name));
        Map<String, String> query = new HashMap<>();
        if (in.getQueryString() != null) {
            for (String pair : in.getQueryString().split("&")) {
                String[] kv = pair.split("=", 2);
                query.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                        kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
            }
        }
        byte[] body = in.getInputStream().readNBytes(100_001);
        Router.Res res = router.handle(new Req(in.getMethod(), in.getRequestURI(), query, headers,
                new String(body, StandardCharsets.UTF_8), in.getRemoteAddr()));
        out.setStatus(res.status());
        res.headers().forEach(out::setHeader);
        out.getOutputStream().write(res.body().getBytes(StandardCharsets.UTF_8));
    }
}
