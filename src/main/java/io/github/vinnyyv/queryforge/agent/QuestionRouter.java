package io.github.vinnyyv.queryforge.agent;

import io.github.vinnyyv.queryforge.config.AgentProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Adaptive complexity router: before the ReAct loop, assigns the question a tier ({@link Tier}) and returns a {@link RouteDecision}.
 * <p>
 * <b>Why heuristics instead of an LLM classifier</b>: zero extra LLM calls (model quota is a hard constraint here),
 * deterministic, explainable, and the reason is written to the trace. The keyword lists reuse the business terms of the
 * schema catalog, but are <b>deliberately split into two groups</b> that encode the lessons of an earlier A/B test:
 * <ul>
 *   <li><b>Strict metric terms</b> ({@link #HARD_METRIC_TERMS}) → COMPLEX + Critic on:
 *       sales/GMV/sell-through/refund rate/redemption rate/delivery rate/AOV/repeat purchase… each has one correct
 *       formula and getting it wrong raises no error (where the Critic pays off; it fixed denominator and de-dup mistakes).</li>
 *   <li><b>Ambiguous dimensions</b> ({@link #FUZZY_DIMENSION_TERMS}) → no tier upgrade, no Critic:
 *       city/category… have several valid readings (registration vs shipping city). The Critic over-corrected exactly these,
 *       e.g. insisting "orders per city" must use the shipping city and sending the model into re-query loops.</li>
 * </ul>
 * Note that "city" is also a business term in the catalog; naively reusing all TERMS would mark it as sensitive and
 * enable the Critic, which is exactly that trap. So the strict terms are <b>hand-picked</b> and exclude ambiguous or low-risk ones.
 * <p>
 * <b>Fail-safe</b>: CHITCHAT needs three conditions (chit-chat phrase + short question + no query signal);
 * when unsure, fall back to SIMPLE with tools. Treating chit-chat as a query costs a few steps; the reverse gives a wrong answer.
 * <p>
 * With router.enabled=false it falls back to the original behaviour: always COMPLEX + the global reflect switch (A/B baseline).
 */
@Component
public class QuestionRouter {

    private static final Logger log = LoggerFactory.getLogger(QuestionRouter.class);

    /**
     * Strict metric terms: a hit upgrades to COMPLEX and enables the Critic. Hand-picked:
     * definitions with one correct formula that fail silently; ambiguous or low-risk terms (city, category, dates, stock) are excluded.
     */
    private static final List<String> HARD_METRIC_TERMS = List.of(
            "gmv", "sales", "revenue", "turnover rate", "sell-through", "refund rate", "cancellation rate",
            "redemption", "delivery rate", "fulfillment", "rejection rate", "average order value", "aov",
            "unit price per item", "repeat purchase", "repurchase", "payment success rate", "paid amount");

    /**
     * Ambiguous dimensions: several valid readings, where the Critic tends to hurt (the city Top-5 / shipping-address loop).
     * Only used to recognise an ambiguous question, never to upgrade the tier; such questions stay SIMPLE without the Critic.
     */
    private static final List<String> FUZZY_DIMENSION_TERMS = List.of(
            "city", "cities", "region", "weekend", "weekday");

    /** Chit-chat / meta signals. CHITCHAT only when one matches, the question is short and there is no query signal. */
    private static final List<String> CHITCHAT_HINTS = List.of(
            "hello", "who are you", "what can you do", "help", "thanks", "thank you", "bye");

    /** Query signals: any hit rules out CHITCHAT (better to run a few extra steps than to answer the wrong thing). */
    private static final List<String> QUERY_SIGNALS = List.of(
            "how many", "how much", "which", "what is", "rank", "top", "share", "distribution", "trend",
            "highest", "lowest", "most", "least", "average", "count", "compare", "last month", "this month",
            "this year", "last year", "recent", "per ", "each", "daily", "monthly");

    /** Short-question threshold (characters): longer messages are not CHITCHAT even with a chit-chat phrase. */
    private static final int CHITCHAT_MAX_LEN = 15;

    private final AgentProperties props;

    public QuestionRouter(AgentProperties props) {
        this.props = props;
    }

    public RouteDecision route(String question) {
        AgentProperties.Router cfg = props.router();

        // Router disabled: original behaviour, the A/B baseline
        if (cfg == null || !cfg.enabled()) {
            boolean reflect = props.reflect().enabled();
            return new RouteDecision(Tier.COMPLEX, true, reflect, props.maxRounds(),
                    "router disabled, falling back to COMPLEX + global critic(" + reflect + ")");
        }

        String q = question == null ? "" : question.toLowerCase();

        // 1) Strict metric terms first: COMPLEX + Critic (even short questions are never mistaken for chit-chat)
        String hit = firstMatch(q, HARD_METRIC_TERMS);
        if (hit != null) {
            return new RouteDecision(Tier.COMPLEX, true, true, cfg.complexMaxRounds(),
                    "matched strict metric term '" + hit + "', needs an exact definition, critic on");
        }

        // 2) Chit-chat short-circuit: phrase + short + no query signal, all three required (conservative)
        String chitchatHit = firstMatch(q, CHITCHAT_HINTS);
        String querySignal = firstMatch(q, QUERY_SIGNALS);
        if (chitchatHit != null && q.length() <= CHITCHAT_MAX_LEN && querySignal == null) {
            return new RouteDecision(Tier.CHITCHAT, false, false, 0,
                    "matched chit-chat phrase '" + chitchatHit + "', short and no query signal, answer directly");
        }

        // 3) Everything else is SIMPLE: tools, fewer rounds, no Critic.
        //    Ambiguous-dimension questions (city/weekend) land here on purpose, so the Critic cannot over-correct them
        String fuzzy = firstMatch(q, FUZZY_DIMENSION_TERMS);
        String reason = fuzzy != null
                ? "contains ambiguous dimension '" + fuzzy + "', use tools without the critic to avoid over-correction"
                : "regular query, use tools with fewer rounds and no critic";
        return new RouteDecision(Tier.SIMPLE, true, false, cfg.simpleMaxRounds(), reason);
    }

    /** Returns the first term found as a substring of q (q is lower-cased; lists include lower-case forms), or null */
    private static String firstMatch(String q, List<String> terms) {
        for (String t : terms) {
            if (q.contains(t)) {
                return t;
            }
        }
        return null;
    }
}
