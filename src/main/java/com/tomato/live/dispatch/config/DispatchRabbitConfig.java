package com.tomato.live.dispatch.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class DispatchRabbitConfig {
    public static final String EXCHANGE = "tomato.dispatch";
    public static final String QUEUE = "tomato.dispatch.ready";
    public static final String ROUTING_KEY = "order.ready";

    @Bean
    public DirectExchange dispatchExchange() {
        return new DirectExchange(EXCHANGE, true, false);
    }

    @Bean
    public Queue dispatchQueue() {
        return new Queue(QUEUE, true);
    }

    @Bean
    public Binding dispatchBinding(Queue dispatchQueue,
                                  DirectExchange dispatchExchange) {
        return BindingBuilder.bind(dispatchQueue)
                .to(dispatchExchange)
                .with(ROUTING_KEY);
    }

    @Bean
    public MessageConverter dispatchMessageConverter() {
        return new JacksonJsonMessageConverter();
    }
}
