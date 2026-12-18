// Codex 辅助实现。显式指定专用的本机空 Redis 才能运行，避免改动共享缓存。
package org.openhis.outpatient.department;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import com.fasterxml.jackson.databind.ObjectMapper;


import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles({"test", "redis"})
@EnabledIfEnvironmentVariable(named = "HIS_TEST_REDIS_PORT", matches = "[0-9]+")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:redis_directory_test;MODE=MySQL",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=${HIS_TEST_REDIS_PORT}"
})
class RedisDirectoryIT {
    @Autowired DepartmentCatalog catalog;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper mapper;

    @Test
    void onlyPublicDepartmentFieldsAreCachedAndSecondReadHitsRedis() throws Exception {
        String key = "his:departments::active";
        assertThat(redis.hasKey(key)).as("请使用新的空 Redis 实例").isFalse();
        var first = catalog.listActive();
        assertThat(first).hasSize(3);
        long ttl = redis.getExpire(key);
        assertThat(ttl).isBetween(1L, 300L);
        var cached = mapper.readTree(redis.opsForValue().get(key));
        assertThat(cached.size()).isEqualTo(3);
        cached.forEach(row -> {
            assertThat(row.size()).isEqualTo(2);
            assertThat(row.has("id") && row.has("name")).isTrue();
        });
        db.update("UPDATE department SET dept_name = ? WHERE id = 1", "缓存复测");
        assertThat(catalog.listActive()).containsExactlyElementsOf(first);
        assertThat(redis.delete(key)).isTrue();
        assertThat(catalog.listActive().get(0).name()).isEqualTo("缓存复测");
        redis.delete(key);
        System.out.println("Redis TTL " + ttl + "s, public rows " + cached.size()
                + ", cache hit and reload after eviction verified.");
    }
}
