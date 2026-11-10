package com.dataresearch.agent.config;

import org.apache.ibatis.session.LocalCacheScope;
import org.mybatis.spring.boot.autoconfigure.ConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Mapper XML 与接口放在相同类路径下，由 MyBatis 自动加载。 */
@Configuration
public class MyBatisConfig {
    @Bean
    public ConfigurationCustomizer databaseQueryConfiguration() {
        // 每次实际查询数据库，避免事务内复用旧的停止标记或进度结果。
        return configuration -> configuration.setLocalCacheScope(LocalCacheScope.STATEMENT);
    }
}
