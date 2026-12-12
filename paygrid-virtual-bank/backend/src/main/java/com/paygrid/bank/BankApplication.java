package com.paygrid.bank;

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
public class BankApplication {
    public static void main(String[] args) { SpringApplication.run(BankApplication.class, args); }

    @Bean BankApp bankApp(DataSource ds, Environment env) { return new BankApp(ds, env::getProperty); }

    @Bean ServletRegistrationBean<HttpServlet> api(BankApp app) {
        return new ServletRegistrationBean<>(new KitServlet(app.router()), "/*");
    }

    @Bean ApplicationRunner seed(BankApp app) { return args -> app.start(); }
}
