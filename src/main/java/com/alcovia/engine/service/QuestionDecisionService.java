package com.alcovia.engine.service;

import com.alcovia.engine.config.ClockService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Stage 5 decision model - deliberately RULE-BASED.
 *
 * Why not an LLM here: the requirement "never show a question that contradicts an earlier answer" is a hard
 * guarantee, and a deterministic rule engine gives it for free (and is auditable, testable, editable by ops).
 * An LLM would be useful only AROUND this engine (e.g. suggesting new branching rules to admins, or
 * summarising free-text answers for the CRO) - never in the path that decides what the student sees.
 *
 * The tree is an ordered JSON array. A question may carry "showIf": a condition or an array of conditions
 * (AND) of the form {"questionId": "...", "equals"|"notEquals": "x"} or {"questionId": "...", "in": ["x","y"]}.
 * A question is visible only if every condition holds AND the question it depends on is itself visible and
 * answered. So hiding "q_exam" answers retroactively hides everything that depended on it.
 */
@Service
public class QuestionDecisionService {

    private final ClockService clockService;
    private final ObjectMapper mapper = new ObjectMapper();

    public QuestionDecisionService(ClockService clockService) {
        this.clockService = clockService;
    }

    public record Question(String id, String text, String hint, List<String> options, List<JsonNode> conditions) {
    }

    /** Result of evaluating the tree against the answers so far. */
    public record Progress(Optional<Question> next, Map<String, String> effectiveAnswers) {
    }

    public Progress evaluate(Map<String, String> answers) {
        List<Question> tree = parseTree(clockService.getConfig().getQuestionTreeJson());
        Map<String, String> effective = new LinkedHashMap<>();
        for (Question q : tree) {
            if (!conditionsHold(q, effective)) {
                continue; // hidden: its stale answer (if any) is ignored
            }
            String a = answers.get(q.id());
            if (a != null && q.options().contains(a)) {
                effective.put(q.id(), a);
            } else {
                return new Progress(Optional.of(q), effective);
            }
        }
        return new Progress(Optional.empty(), effective);
    }

    public Optional<Question> getNextQuestion(Map<String, String> answers) {
        return evaluate(answers).next();
    }

    /** An answer is accepted only for the question we are actually asking, with one of its options. */
    public String validateAnswer(Map<String, String> answers, String questionId, String answer) {
        Optional<Question> next = getNextQuestion(answers);
        if (next.isEmpty()) {
            return "Onboarding questions are already complete.";
        }
        if (!next.get().id().equals(questionId)) {
            return "That question is no longer current. Please answer the question shown.";
        }
        if (answer == null || !next.get().options().contains(answer)) {
            return "Please pick one of the listed options.";
        }
        return null;
    }

    private boolean conditionsHold(Question q, Map<String, String> effective) {
        for (JsonNode c : q.conditions()) {
            String actual = effective.get(c.path("questionId").asText());
            if (actual == null) {
                return false; // dependency hidden or unanswered
            }
            if (c.has("equals") && !actual.equalsIgnoreCase(c.get("equals").asText())) {
                return false;
            }
            if (c.has("notEquals") && actual.equalsIgnoreCase(c.get("notEquals").asText())) {
                return false;
            }
            if (c.has("in")) {
                boolean match = false;
                for (JsonNode v : c.get("in")) {
                    match |= actual.equalsIgnoreCase(v.asText());
                }
                if (!match) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---------- parsing & validation (also used when the admin saves the tree) ----------

    /** A question's "showIf" as a list of conditions: absent -> none, object -> one, array -> all. */
    private static List<JsonNode> conditionsOf(JsonNode question) {
        List<JsonNode> conds = new ArrayList<>();
        JsonNode showIf = question.get("showIf");
        if (showIf != null && showIf.isArray()) {
            showIf.forEach(conds::add);
        } else if (showIf != null && showIf.isObject()) {
            conds.add(showIf);
        }
        return conds;
    }

    public List<Question> parseTree(String json) {
        try {
            List<Question> out = new ArrayList<>();
            for (JsonNode n : mapper.readTree(json)) {
                List<String> opts = new ArrayList<>();
                n.path("options").forEach(o -> opts.add(o.asText()));
                out.add(new Question(n.path("id").asText(), n.path("text").asText(),
                        n.path("hint").asText(null), opts, conditionsOf(n)));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Question tree in config is not valid JSON: " + e.getMessage(), e);
        }
    }

    /** @return human-readable problems; empty list means the tree is safe to save. */
    public List<String> validateTree(String json) {
        List<String> errors = new ArrayList<>();
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return List.of("Not valid JSON: " + e.getOriginalMessage());
        }
        if (root == null || !root.isArray() || root.isEmpty()) {
            return List.of("The tree must be a non-empty JSON array of questions.");
        }
        Map<String, Set<String>> optionsById = new LinkedHashMap<>();
        int i = 0;
        for (JsonNode q : root) {
            i++;
            String id = q.path("id").asText("").trim();
            String label = "Question #" + i + (id.isEmpty() ? "" : " (" + id + ")");
            if (id.isEmpty()) {
                errors.add(label + ": missing \"id\".");
                continue;
            }
            if (optionsById.containsKey(id)) {
                errors.add(label + ": duplicate id.");
            }
            if (q.path("text").asText("").isBlank()) {
                errors.add(label + ": missing \"text\".");
            }
            Set<String> opts = new LinkedHashSet<>();
            if (!q.path("options").isArray() || q.path("options").size() < 2) {
                errors.add(label + ": \"options\" must be an array with at least 2 entries.");
            } else {
                q.get("options").forEach(o -> opts.add(o.asText()));
                if (opts.size() != q.get("options").size()) {
                    errors.add(label + ": options must be unique.");
                }
            }
            for (JsonNode c : conditionsOf(q)) {
                String dep = c.path("questionId").asText("");
                if (!optionsById.containsKey(dep)) {
                    errors.add(label + ": showIf refers to \"" + dep + "\", which must be an EARLIER question.");
                    continue;
                }
                if (!c.has("equals") && !c.has("notEquals") && !c.has("in")) {
                    errors.add(label + ": showIf needs one of equals / notEquals / in.");
                }
                List<String> values = new ArrayList<>();
                if (c.has("equals")) values.add(c.get("equals").asText());
                if (c.has("notEquals")) values.add(c.get("notEquals").asText());
                if (c.has("in")) c.get("in").forEach(v -> values.add(v.asText()));
                for (String v : values) {
                    boolean known = optionsById.get(dep).stream().anyMatch(o -> o.equalsIgnoreCase(v));
                    if (!known) {
                        errors.add(label + ": showIf value \"" + v + "\" is not an option of \"" + dep + "\".");
                    }
                }
            }
            optionsById.put(id, opts);
        }
        return errors;
    }

    // ---------- answers (de)serialisation ----------

    public Map<String, String> parseAnswers(String json) {
        try {
            return new LinkedHashMap<>(mapper.readValue(json == null || json.isBlank() ? "{}" : json,
                    new TypeReference<Map<String, String>>() {}));
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    public String toJson(Map<String, String> answers) {
        try {
            return mapper.writeValueAsString(answers);
        } catch (Exception e) {
            return "{}";
        }
    }
}
