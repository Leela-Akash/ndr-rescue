package com.ndrrescue;

import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class AppConfig {

    /** All dates are Indian dates, whatever time zone the server runs in. */
    @Bean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Kolkata"));
    }

    /**
     * Accepts Neon's connection string (postgresql://user:password@host/db?sslmode=require) as well
     * as a JDBC URL. The pool keeps no idle connections, so Neon can scale to zero.
     */
    @Bean
    DataSource dataSource(@Value("${app.database-url}") String url) {
        HikariDataSource pool = new HikariDataSource();
        // A value pasted into a hosting dashboard easily picks up spaces or quotes.
        url = url.strip().replaceAll("^[\"']|[\"']$", "");
        if (url.startsWith("jdbc:")) {
            pool.setJdbcUrl(url);
        } else {
            URI uri;
            try {
                uri = URI.create(url);
            } catch (IllegalArgumentException e) {
                // The original message quotes the whole URL, password included.
                throw new IllegalStateException("DATABASE_URL is malformed");
            }
            String[] login = uri.getRawUserInfo() == null ? new String[0] : uri.getRawUserInfo().split(":", 2);
            if (login.length < 2 || uri.getHost() == null) {
                // Say what is wrong without repeating any part of the value.
                throw new IllegalStateException(
                        "DATABASE_URL must look like postgresql://user:password@host/database");
            }
            String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
            String query = uri.getQuery() == null ? "" : "?" + uri.getQuery().replaceAll("&?channel_binding=[^&]*", "");
            pool.setJdbcUrl("jdbc:postgresql://" + uri.getHost() + port + uri.getPath() + query);
            pool.setUsername(URLDecoder.decode(login[0], StandardCharsets.UTF_8));
            pool.setPassword(URLDecoder.decode(login[1], StandardCharsets.UTF_8));
        }
        pool.setMaximumPoolSize(4);
        pool.setMinimumIdle(0);
        pool.setIdleTimeout(60_000);
        pool.setConnectionTimeout(10_000);
        return pool;
    }
}
