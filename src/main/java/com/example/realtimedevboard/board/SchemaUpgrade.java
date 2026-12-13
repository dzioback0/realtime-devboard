package com.example.realtimedevboard.board;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Atnaujina senesnių versijų sukurtas duomenų bazes; saugu vykdyti kelis kartus, vykdoma kiekvieno paleidimo metu.
 * Supaprastinimas: rankomis rašytas SQL vietoj Flyway; pereiti prie Flyway, kai prireiks antro schemos pakeitimo.
 */
@Component
@Order(0)
class SchemaUpgrade implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaUpgrade.class);
    private final JdbcTemplate jdbc;

    SchemaUpgrade(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        // ddl-auto=update niekada neišplečia Hibernate enum CHECK apribojimo, todėl ARROW būtų atmestas.
        // Elementų tipus vis tiek tikrina ElementType enum aplikacijoje.
        jdbc.execute("ALTER TABLE board_element DROP CONSTRAINT IF EXISTS board_element_type_check");
        // Tas pats su kalbomis: trečiai kalbai neturi reikėti keisti duomenų bazės.
        jdbc.execute("ALTER TABLE board_element DROP CONSTRAINT IF EXISTS board_element_language_check");
        // Anksčiau figūros forma buvo saugoma content lauke; dabar content yra užrašas figūros viduje.
        int moved = jdbc.update("UPDATE board_element SET shape = content, content = '' "
                + "WHERE type = 'SHAPE' AND shape IS NULL AND content IN ('RECT', 'CIRCLE')");
        if (moved > 0) {
            log.info("Moved shape kind out of content for {} elements", moved);
        }
    }
}
