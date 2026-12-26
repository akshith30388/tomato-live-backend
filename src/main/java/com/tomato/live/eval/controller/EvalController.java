package com.tomato.live.eval.controller;

import com.tomato.live.eval.dto.EvalActorsRequest;
import com.tomato.live.eval.dto.EvalActorsResponse;
import com.tomato.live.eval.service.EvalActorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/eval")
@Tag(name = "Evaluation")
@ConditionalOnProperty(name = "app.eval.enabled", havingValue = "true")
public class EvalController {
    private final EvalActorService evalActorService;

    public EvalController(EvalActorService evalActorService) {
        this.evalActorService = evalActorService;
    }

    @PostMapping("/actors")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            summary = "Create evaluation riders, restaurants, and customers",
            description = "Enabled only when app.eval.enabled=true.")
    public EvalActorsResponse createActors(
            @Valid @RequestBody EvalActorsRequest request) {
        return evalActorService.createActors(request);
    }
}
