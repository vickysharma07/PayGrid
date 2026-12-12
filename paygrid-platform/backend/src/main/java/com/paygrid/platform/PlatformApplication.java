package com.paygrid.platform;

import com.paygrid.kit.KitServlet;
import jakarta.servlet.http.HttpServlet;
import javax.sql.DataSource;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@SpringBootApplication
public class PlatformApplication {
    public static void main(String[] args) { SpringApplication.run(PlatformApplication.class, args); }

    @Bean(destroyMethod = "stop") PlatformApp platformApp(DataSource ds, Environment env) { return new PlatformApp(ds, env::getProperty); }

    @Bean ServletRegistrationBean<HttpServlet> api(PlatformApp app) {
        return new ServletRegistrationBean<>(new KitServlet(app.router()), "/*");
    }

    @Bean ApplicationRunner startWorkers(PlatformApp app) { return args -> app.start(); }
}
