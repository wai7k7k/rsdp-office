package com.rsdp.officeproduct.importer.office.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.rsdp.officeproduct.importer.config.JsonbTypeHandler;
import com.rsdp.officeproduct.importer.office.entity.OfficeMeetingWizard;
import com.rsdp.officeproduct.importer.office.mapper.OfficeMeetingWizardMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "RSDP_TEST_POSTGRES_URL", matches = ".+")
class MeetingWizardPostgresTest {
    @Test void migrationIsRepeatableAndRevisionUpdateIsAtomic() throws Exception {
        String url = System.getenv("RSDP_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("RSDP_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("RSDP_TEST_POSTGRES_PASSWORD", "");
        var database = new DriverManagerDataSource(url, user, password);
        String schema = "meeting_wizard_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = database.getConnection(); var statement = connection.createStatement()) {
            statement.execute("create schema " + schema);
        }
        try {
            var scoped = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password);
            try (var connection = scoped.getConnection(); var statement = connection.createStatement()) {
                statement.execute("create table office_design_floor(floor_id varchar(64) primary key)");
                statement.execute("insert into office_design_floor values ('FLOOR-1')");
                var migration = new ClassPathResource("db/migrations/20261125_meeting_wizard.sql");
                ScriptUtils.executeSqlScript(connection, migration);
                ScriptUtils.executeSqlScript(connection, migration);
            }
            var configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.getTypeHandlerRegistry().register(JsonbTypeHandler.class);
            configuration.addMapper(OfficeMeetingWizardMapper.class);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setConfiguration(configuration);
            factory.setDataSource(scoped);
            factory.afterPropertiesSet();
            try (var session = factory.getObject().openSession(true)) {
                var mapper = session.getMapper(OfficeMeetingWizardMapper.class);
                var wizard = new OfficeMeetingWizard();
                wizard.setWizardId("MW-1");
                wizard.setFloorId("FLOOR-1");
                wizard.setZoneId("ZONE-1");
                wizard.setRuleVersion("V1.3");
                wizard.setStatus("DRAFT");
                wizard.setCurrentNodeId("usage");
                wizard.setRevision(1);
                wizard.setBaseCanvasRevision(1);
                wizard.setSpaceFingerprint("SPACE");
                wizard.setAnswersJson("{}");
                wizard.setCreatedAt(LocalDateTime.now());
                wizard.setUpdatedAt(LocalDateTime.now());
                mapper.insert(wizard);
                assertEquals("{}", mapper.selectByZone("FLOOR-1", "ZONE-1").getAnswersJson());
                int updated = mapper.updateProgress("MW-1", 1, "REVIEW", "DRAFT", "{}", null,
                    null, null, null, LocalDateTime.now());
                assertEquals(1, updated);
                assertEquals(0, mapper.updateProgress("MW-1", 1, "REVIEW", "DRAFT", "{}", null,
                    null, null, null, LocalDateTime.now()));
                assertEquals(2, mapper.selectById("MW-1").getRevision());
            }
        } finally {
            try (var connection = database.getConnection(); var statement = connection.createStatement()) {
                statement.execute("drop schema " + schema + " cascade");
            }
        }
    }
}
