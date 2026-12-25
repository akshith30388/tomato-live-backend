package com.tomato.live.dispatch;

import com.tomato.live.dispatch.config.DispatchRabbitConfig;
import com.tomato.live.dispatch.dto.DispatchMessage;
import org.aopalliance.aop.Advice;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory.ConfirmType;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.aop.framework.ProxyFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

@Testcontainers(disabledWithoutDocker = true)
class RabbitDispatchIntegrationTest {
    private static final String TEST_USERNAME = "dispatch_test";
    private static final String TEST_PASSWORD = "dispatch_test";

    @Container
    static final GenericContainer<?> rabbit =
            new GenericContainer<>(
                    DockerImageName.parse("rabbitmq:4.4.2-management-alpine"))
                    .withExposedPorts(5672)
                    .withEnv("RABBITMQ_DEFAULT_USER", TEST_USERNAME)
                    .withEnv("RABBITMQ_DEFAULT_PASS", TEST_PASSWORD)
                    .withStartupTimeout(java.time.Duration.ofMinutes(2))
                    .waitingFor(Wait.forLogMessage(
                            ".*Server startup complete.*\\n", 1));

    private static CachingConnectionFactory connectionFactory;
    private static RabbitTemplate rabbitTemplate;
    private static JacksonJsonMessageConverter messageConverter;

    @BeforeAll
    static void configureBroker() {
        connectionFactory = new CachingConnectionFactory(
                rabbit.getHost(), rabbit.getMappedPort(5672));
        connectionFactory.setUsername(TEST_USERNAME);
        connectionFactory.setPassword(TEST_PASSWORD);
        connectionFactory.setPublisherConfirmType(ConfirmType.CORRELATED);
        connectionFactory.setPublisherReturns(true);

        rabbitTemplate = new RabbitTemplate(connectionFactory);
        rabbitTemplate.setMandatory(true);
        messageConverter = new JacksonJsonMessageConverter(
                DispatchMessage.class.getPackageName());
        rabbitTemplate.setMessageConverter(messageConverter);

        DispatchRabbitConfig config = new DispatchRabbitConfig();
        RabbitAdmin admin = new RabbitAdmin(connectionFactory);
        admin.declareExchange(config.dispatchExchange());
        admin.declareQueue(config.dispatchQueue());
        admin.declareQueue(config.dispatchDeadLetterQueue());
        Binding dispatchBinding = config.dispatchBinding(
                config.dispatchQueue(), config.dispatchExchange());
        Binding deadLetterBinding = config.dispatchDeadLetterBinding(
                config.dispatchDeadLetterQueue(),
                config.dispatchDeadLetterExchange());
        admin.declareBinding(dispatchBinding);
        admin.declareExchange(config.dispatchDeadLetterExchange());
        admin.declareBinding(deadLetterBinding);
    }

    @AfterAll
    static void closeConnectionFactory() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @Test
    void confirmsPersistentDispatchMessageAndReceivesItFromDurableQueue()
            throws Exception {
        UUID orderId = UUID.randomUUID();
        DispatchMessage payload = new DispatchMessage(
                orderId, UUID.randomUUID(),
                new java.math.BigDecimal("17.38"),
                new java.math.BigDecimal("78.48"));
        CorrelationData correlation = new CorrelationData(UUID.randomUUID().toString());

        rabbitTemplate.convertAndSend(
                DispatchRabbitConfig.EXCHANGE,
                DispatchRabbitConfig.ROUTING_KEY,
                payload,
                message -> {
                    message.getMessageProperties()
                            .setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                    return message;
                },
                correlation);

        assertTrue(correlation.getFuture().get(5, TimeUnit.SECONDS).isAck());
        Message received = rabbitTemplate.receive(DispatchRabbitConfig.QUEUE, 5000);
        assertNotNull(received);
        assertEquals(MessageDeliveryMode.PERSISTENT,
                received.getMessageProperties().getReceivedDeliveryMode());
        DispatchMessage decoded =
                (DispatchMessage) messageConverter.fromMessage(received);
        assertEquals(orderId, decoded.orderId());
    }

    @Test
    void retriesFailedConsumerThenConfirmsDeadLetterRepublish() {
        AtomicInteger attempts = new AtomicInteger();
        FailingConsumer target = new FailingConsumer(attempts);
        ProxyFactory proxyFactory = new ProxyFactory(target);
        Advice retryAdvice =
                new DispatchRabbitConfig().dispatchRetryAdvice(rabbitTemplate);
        proxyFactory.addAdvice(retryAdvice);
        FailingConsumerContract consumer =
                (FailingConsumerContract) proxyFactory.getProxy();
        Message failedMessage = new Message(
                ("{\"orderId\":\"" + UUID.randomUUID() + "\"}")
                        .getBytes(StandardCharsets.UTF_8),
                new MessageProperties());

        consumer.consume(failedMessage);

        assertEquals(3, attempts.get());
        Message deadLetter = rabbitTemplate.receive(
                DispatchRabbitConfig.DEAD_LETTER_QUEUE, 5000);
        assertNotNull(deadLetter);
        assertArrayEquals(failedMessage.getBody(),
                deadLetter.getBody());
    }

    private interface FailingConsumerContract {
        void consume(Message message);
    }

    private static final class FailingConsumer
            implements FailingConsumerContract {
        private final AtomicInteger attempts;

        private FailingConsumer(AtomicInteger attempts) {
            this.attempts = attempts;
        }

        @Override
        public void consume(Message message) {
            attempts.incrementAndGet();
            throw new IllegalStateException("Simulated transient consumer failure");
        }
    }
}
