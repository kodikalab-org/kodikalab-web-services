package com.kodika.kodikalab.agent.app.tools;

import org.springframework.ai.tool.annotation.ToolParam;

/** A candidate the model picked and, optionally, why. */
public record ProblemSelection(
        @ToolParam(description = "Candidate key returned by the recommendation tool, such as C1.") String key,
        @ToolParam(required = false, description = "One short sentence in Spanish on why it fits, without "
                + "figures.") String reason) {
}
