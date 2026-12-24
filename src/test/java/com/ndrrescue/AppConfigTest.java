package com.ndrrescue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AppConfigTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "postgresql://host.example/db", "postgresql://user@host.example/db",
        "DATABASE_URL=x", "host.example/db"})
    void aValueWithoutUserAndPasswordSaysSoPlainly(String url) {
        assertThatThrownBy(() -> new AppConfig().dataSource(url))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DATABASE_URL")
                .hasMessageNotContaining("host.example");
    }

    @Test
    void quotesAndSpacesFromPastingAreIgnored() {
        var pool = (HikariDataSource) new AppConfig().dataSource(" \"postgresql://u:p@host.example/db\" ");

        assertThat(pool.getJdbcUrl()).isEqualTo("jdbc:postgresql://host.example/db");
        assertThat(pool.getUsername()).isEqualTo("u");
    }
}
