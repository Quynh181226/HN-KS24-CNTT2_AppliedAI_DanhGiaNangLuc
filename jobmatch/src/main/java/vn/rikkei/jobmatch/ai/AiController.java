package vn.rikkei.jobmatch.ai;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final AiMatchService aiMatchService;

    public AiController(AiMatchService aiMatchService) {
        this.aiMatchService = aiMatchService;
    }

    @PostMapping("/match")
    public AiMatchResponse match(@Valid @RequestBody AiMatchRequest request) {
        return aiMatchService.match(request);
    }
}
