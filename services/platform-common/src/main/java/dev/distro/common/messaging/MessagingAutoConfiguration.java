package dev.distro.common.messaging;

import dev.distro.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.backoff.FixedBackOff;

import java.util.ArrayList;
import java.util.List;

@AutoConfiguration(after = {KafkaAutoConfiguration.class, DataSourceAutoConfiguration.class,
        JdbcTemplateAutoConfiguration.class})
public class MessagingAutoConfiguration {

    /**
     * Each service declares every topic up front with the same partition count, and the broker
     * has auto-creation turned off. Otherwise whichever client touched a topic first would
     * create it with broker defaults, and the dead-letter topic could end up with fewer
     * partitions than the topic it shadows (the recoverer writes to the same partition number).
     */
    @Bean
    public KafkaAdmin.NewTopics distroTopics(@Value("${distro.kafka.partitions:3}") int partitions,
                                             @Value("${distro.kafka.replicas:1}") short replicas) {
        List<NewTopic> topics = new ArrayList<>();
        for (String name : Topics.ALL) {
            topics.add(TopicBuilder.name(name).partitions(partitions).replicas(replicas).build());
            topics.add(TopicBuilder.name(name + Topics.DLT_SUFFIX).partitions(partitions).replicas(replicas).build());
        }
        return new KafkaAdmin.NewTopics(topics.toArray(NewTopic[]::new));
    }

    /**
     * Retry a failing record a few times (transient DB or network trouble), then park it on
     * {@code <topic>.DLT} so one poison message cannot block its partition forever.
     */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template,
                                                 @Value("${distro.kafka.retry-interval-ms:500}") long interval,
                                                 @Value("${distro.kafka.retry-attempts:3}") long attempts) {
        DefaultErrorHandler handler = new DefaultErrorHandler(
                new DeadLetterPublishingRecoverer(template), new FixedBackOff(interval, attempts));
        handler.addNotRetryableExceptions(MalformedEventException.class);
        return handler;
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.jdbc.core.JdbcTemplate")
    @ConditionalOnBean(JdbcTemplate.class)
    @EnableScheduling
    static class OutboxConfiguration {

        @Bean
        public OutboxWriter outboxWriter(JdbcTemplate jdbc) {
            return new OutboxWriter(jdbc);
        }

        @Bean
        public Inbox inbox(JdbcTemplate jdbc) {
            return new Inbox(jdbc);
        }

        @Bean
        @ConditionalOnProperty(name = "distro.outbox.relay-enabled", havingValue = "true", matchIfMissing = true)
        public OutboxRelay outboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka,
                                       PlatformTransactionManager txManager,
                                       @Value("${distro.outbox.batch-size:100}") int batchSize) {
            return new OutboxRelay(jdbc, kafka, new TransactionTemplate(txManager), batchSize);
        }
    }
}
