package com.paygrid.store;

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
public class StoreApplication {
    public static void main(String[] args) { SpringApplication.run(StoreApplication.class, args); }

    @Bean StoreApp storeApp(DataSource ds, Environment env) { return new StoreApp(ds, env::getProperty); }

    @Bean ServletRegistrationBean<HttpServlet> api(StoreApp app) {
        return new ServletRegistrationBean<>(new KitServlet(app.router()), "/*");
    }

    @Bean ApplicationRunner seed(StoreApp app) { return args -> app.start(); }
}
