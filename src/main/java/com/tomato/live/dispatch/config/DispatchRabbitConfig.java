package com.tomato.live.dispatch.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecovererWithConfirms;
import org.aopalliance.aop.Advice;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Qualifier;

@Configuration
public class DispatchRabbitConfig {
    public static final String EXCHANGE = "tomato.dispatch";
    public static final String QUEUE = "tomato.dispatch.ready";
    public static final String ROUTING_KEY = "order.ready";
    public static final String DEAD_LETTER_EXCHANGE = "tomato.dispatch.dlx";
    public static final String DEAD_LETTER_QUEUE = "tomato.dispatch.dead";
    public static final String DEAD_LETTER_ROUTING_KEY = "order.ready.dead";

    @Bean
    public DirectExchange dispatchExchange() {
        return new DirectExchange(EXCHANGE, true, false);
    }

    @Bean
    public Queue dispatchQueue() {
        return new Queue(QUEUE, true);
    }

    @Bean
    public DirectExchange dispatchDeadLetterExchange() {
        return new DirectExchange(DEAD_LETTER_EXCHANGE, true, false);
    }

    @Bean
    public Queue dispatchDeadLetterQueue() {
        return new Queue(DEAD_LETTER_QUEUE, true);
    }

    @Bean
    public Binding dispatchBinding(
            @Qualifier("dispatchQueue") Queue dispatchQueue,
            @Qualifier("dispatchExchange") DirectExchange dispatchExchange) {
        return BindingBuilder.bind(dispatchQueue)
                .to(dispatchExchange)
                .with(ROUTING_KEY);
    }

    @Bean
    public Binding dispatchDeadLetterBinding(
            @Qualifier("dispatchDeadLetterQueue") Queue deadLetterQueue,
            @Qualifier("dispatchDeadLetterExchange")
            DirectExchange deadLetterExchange) {
        return BindingBuilder.bind(deadLetterQueue)
                .to(deadLetterExchange)
                .with(DEAD_LETTER_ROUTING_KEY);
    }

    @Bean
    public MessageConverter dispatchMessageConverter() {
        return new JacksonJsonMessageConverter();
    }

    @Bean
    public Advice dispatchRetryAdvice(RabbitTemplate rabbitTemplate) {
        RepublishMessageRecovererWithConfirms recoverer =
                new RepublishMessageRecovererWithConfirms(
                        rabbitTemplate,
                        DEAD_LETTER_EXCHANGE,
                        DEAD_LETTER_ROUTING_KEY,
                        CachingConnectionFactory.ConfirmType.CORRELATED);
        recoverer.setConfirmTimeout(5000);
        return RetryInterceptorBuilder.stateless()
                .maxRetries(2)
                .backOffOptions(1000, 2.0, 5000)
                .recoverer(recoverer)
                .build();
    }

    @Bean
    public SimpleRabbitListenerContainerFactory dispatchListenerContainerFactory(
            ConnectionFactory connectionFactory,
            MessageConverter dispatchMessageConverter,
            Advice dispatchRetryAdvice) {
        SimpleRabbitListenerContainerFactory factory =
                new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(dispatchMessageConverter);
        factory.setAcknowledgeMode(AcknowledgeMode.AUTO);
        factory.setDefaultRequeueRejected(true);
        factory.setAdviceChain(dispatchRetryAdvice);
        return factory;
    }

}
