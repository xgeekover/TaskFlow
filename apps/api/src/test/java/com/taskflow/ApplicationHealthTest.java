package com.taskflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.support.IntegrationTest;
import java.time.Clock;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

class ApplicationHealthTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    Clock clock;

    @Autowired
    IdGenerator idGenerator;

    @Autowired
    ApplicationContext applicationContext;

    @Test
    void healthIsUpIncludingDatabaseWithoutDetails() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.db.details").doesNotExist())
                .andExpect(jsonPath("$.components.mail").doesNotExist());
    }

    @Test
    void livenessProbeIsUp() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void readinessProbeIsUpAndIncludesDatabase() throws Exception {
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.readinessState.status").value("UP"));
    }

    @Test
    void infoIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/info")).andExpect(status().isOk());
    }

    @Test
    void otherActuatorEndpointsAreDeniedForAnonymousUsers() throws Exception {
        mockMvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser
    void otherActuatorEndpointsAreDeniedEvenForAuthenticatedUsers() throws Exception {
        mockMvc.perform(get("/actuator/env")).andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/beans")).andExpect(status().isForbidden());
    }

    @Test
    void clockIsUtcWithMicrosecondPrecision() {
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(clock.instant().getNano() % 1_000).isZero();
        // JDK Clock.tick(…, 1µs) 는 millis() 에서 ArithmeticException 을 던진다 — 그 회귀를 막는다.
        long before = System.currentTimeMillis();
        assertThat(clock.millis()).isBetween(before - 1_000, before + 1_000);
    }

    @Test
    void idGeneratorProducesUuidV7() {
        assertThat(idGenerator.newId().version()).isEqualTo(7);
    }

    @Test
    void noDefaultInMemoryUserWithGeneratedPasswordExists() {
        // Boot 기본 사용자는 생성 비밀번호를 로그에 남긴다 — 제외했는지 확인한다.
        assertThat(applicationContext.getBeanNamesForType(InMemoryUserDetailsManager.class)).isEmpty();
    }
}
