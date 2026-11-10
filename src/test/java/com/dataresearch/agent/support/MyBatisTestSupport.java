package com.dataresearch.agent.support;

import com.dataresearch.agent.config.MyBatisConfig;
import org.apache.ibatis.session.Configuration;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;

import javax.sql.DataSource;

/** 使用真实 Mapper XML 和 Spring 管理的连接，测试时无需启动完整应用。 */
public final class MyBatisTestSupport {
    private MyBatisTestSupport() { }

    public static <T> T mapper(DataSource dataSource, Class<T> mapperType) {
        return sessions(dataSource, mapperType).getMapper(mapperType);
    }

    public static SqlSessionTemplate sessions(DataSource dataSource, Class<?>... mapperTypes) {
        try {
            Configuration configuration = new Configuration();
            new MyBatisConfig().databaseQueryConfiguration().customize(configuration);
            SqlSessionFactoryBean factory = new SqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            factory.setConfiguration(configuration);
            var sqlSessionFactory = factory.getObject();
            for (Class<?> mapperType : mapperTypes) {
                configuration.addMapper(mapperType);
            }
            return new SqlSessionTemplate(sqlSessionFactory);
        }
        catch (Exception exception) {
            throw new IllegalStateException("创建 MyBatis 测试会话失败", exception);
        }
    }
}
