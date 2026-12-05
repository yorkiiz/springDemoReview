package com.example.demo.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis 读写分离配置（纯主从模式，无哨兵）
 *
 * 为什么不用 ReadFrom.REPLICA_PREFERRED：
 *   纯主从模式下 Lettuce 没有拓扑发现能力，它不知道从节点在哪。
 *   ReadFrom 只在哨兵/Cluster 模式下生效。所以这里用两个独立的连接工厂。
 *
 * 安全边界（重要）：
 *   写模板是 @Primary，Spring 默认注入的都是它，走主库。
 *   TokenBlackListService 的 hasKey 必须走主库——登出刚写完，立刻读从库
 *   可能因为异步复制读到旧值，导致已登出的 token 还能用，这是安全漏洞。
 *   读模板只给"能接受短暂不一致"的查询场景显式注入使用。
 */
@Configuration
public class RedisReadWriteConfig {

    @Value("${spring.data.redis.host:redis-svc}")
    private String masterHost;

    @Value("${spring.data.redis.port:6379}")
    private int redisPort;

    @Value("${spring.data.redis.password:123456}")
    private String redisPassword;

    @Value("${spring.data.redis.replica-host:redis-replica-svc}")
    private String replicaHost;

    /**
     * 主库连接工厂。@Primary 保证默认注入走主库。
     */
    @Bean(name = "masterConnectionFactory")
    @Primary
    public LettuceConnectionFactory masterConnectionFactory() {
        return buildFactory(masterHost);
    }

    /**
     * 从库连接工厂。连独立的 redis-replica-svc。
     */
    @Bean(name = "replicaConnectionFactory")
    public LettuceConnectionFactory replicaConnectionFactory() {
        return buildFactory(replicaHost);
    }

    /**
     * 写模板（默认）。走主库，可读写。
     */
    @Bean(name = "writeRedisTemplate")
    @Primary
    public StringRedisTemplate writeRedisTemplate(
            @Qualifier("masterConnectionFactory") LettuceConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    /**
     * 读模板。走从库，只读。
     * 只在能接受主从延迟的查询场景显式 @Qualifier("readRedisTemplate") 注入。
     * 禁止用于：JWT 黑名单校验、库存扣减后的查询、任何写后立刻读的场景。
     */
    @Bean(name = "readRedisTemplate")
    public StringRedisTemplate readRedisTemplate(
            @Qualifier("replicaConnectionFactory") LettuceConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    private LettuceConnectionFactory buildFactory(String host) {
        RedisStandaloneConfiguration serverConfig = new RedisStandaloneConfiguration(host, redisPort);
        serverConfig.setPassword(redisPassword);
        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder().build();
        return new LettuceConnectionFactory(serverConfig, clientConfig);
    }
}
