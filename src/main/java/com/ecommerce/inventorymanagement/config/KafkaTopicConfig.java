package com.ecommerce.inventorymanagement.config;

import com.ecommerce.inventorymanagement.event.KafkaTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * Creates the topics this service uses on startup when {@code app.kafka.create-topics} is true.
 *
 * <p>Used for local development and tests only, where it also creates the topics this service
 * consumes so it can start before their producers. In AWS, Terraform owns every topic so the
 * application never needs admin rights on the cluster.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("app.kafka.create-topics")
public class KafkaTopicConfig {

    /**
     * All topics: published, consumed and their dead-letter topics.
     *
     * @param properties application settings
     * @param service this service's name
     * @return the topic definitions
     */
    @Bean
    KafkaAdmin.NewTopics inventoryTopics(AppProperties properties,
            @Value("${spring.application.name}") String service) {
        int partitions = properties.kafka().partitions();
        short replicas = properties.kafka().replicationFactor();
        return new KafkaAdmin.NewTopics(
                topic(KafkaTopics.INVENTORY, partitions, replicas),
                topic(KafkaTopics.PRODUCTS, partitions, replicas),
                topic(KafkaTopics.INVENTORY_COMMANDS, partitions, replicas),
                topic(KafkaTopics.deadLetter(KafkaTopics.PRODUCTS, service), 1, replicas),
                topic(KafkaTopics.deadLetter(KafkaTopics.INVENTORY_COMMANDS, service), 1, replicas));
    }

    private static NewTopic topic(String name, int partitions, short replicas) {
        return TopicBuilder.name(name).partitions(partitions).replicas(replicas).build();
    }
}
