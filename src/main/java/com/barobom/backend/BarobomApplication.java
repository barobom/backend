package com.barobom.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Starts the backend; deployment configuration is supplied through profiles and environment variables. */
@SpringBootApplication
public class BarobomApplication {
    public static void main(String[] args) {
        SpringApplication.run(BarobomApplication.class, args);
    }
}
