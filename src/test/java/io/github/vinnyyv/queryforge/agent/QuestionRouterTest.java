package io.github.vinnyyv.queryforge.agent;

import io.github.vinnyyv.queryforge.config.AgentProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plain unit tests for QuestionRouter, which also serve as executable documentation of the routing design.
 * They focus on two earlier regressions: city Top-N and weekend/weekday questions must land in SIMPLE without the Critic,
 * while strict-metric questions (sales/GMV/sell-through/refund rate/delivery rate) must be upgraded to COMPLEX with the Critic on.
 */
class QuestionRouterTest {

    /** Router on + global reflect on (reflect is only read when the router is off, as the baseline) */
    private static QuestionRouter router(boolean routerEnabled) {
        AgentProperties props = new AgentProperties(
                10,
                new AgentProperties.Sql(3, 10, 200),
                new AgentProperties.BizDatasource("url", "u", "p"),
                new AgentProperties.Rag("localhost", 6380, 8, 20),
                new AgentProperties.Memory(20),
                new AgentProperties.Reflect(true, 1),
                new AgentProperties.Router(routerEnabled, 7, 10));
        return new QuestionRouter(props);
    }

    private static QuestionRouter router() {
        return router(true);
    }

    // ---------- COMPLEX: strict metric terms upgrade the tier and turn the Critic on (where the Critic pays off) ----------

    @Test
    void salesRevenueIsComplexWithReflection() {
        RouteDecision d = router().route("Which category had the highest sales last month?");
        assertThat(d.tier()).isEqualTo(Tier.COMPLEX);
        assertThat(d.reflectEnabled()).isTrue();
        assertThat(d.usesTools()).isTrue();
        assertThat(d.maxRounds()).isEqualTo(10);
    }

    @Test
    void gmvIsComplex() {
        assertThat(router().route("What is the overall GMV this year?").tier()).isEqualTo(Tier.COMPLEX);
    }

    @Test
    void deliveryAndRefundRatesAreComplex() {
        assertThat(router().route("What is the delivery rate for SF Express?").tier()).isEqualTo(Tier.COMPLEX);
        assertThat(router().route("How is the overall refund rate?").tier()).isEqualTo(Tier.COMPLEX);
        assertThat(router().route("Coupon redemption rate").tier()).isEqualTo(Tier.COMPLEX);
        assertThat(router().route("Sell-through rate by category").tier()).isEqualTo(Tier.COMPLEX);
    }

    // ---------- Regression of two earlier pitfalls: ambiguous-dimension questions land in SIMPLE without the Critic ----------

    @Test
    void cityTopNIsSimpleNoReflection() {
        // Earlier, the Critic judged "orders per city" as "should use the shipping city" and dragged the loop past its round limit. It must not review.
        RouteDecision d = router().route("Which city has the most orders?");
        assertThat(d.tier()).isEqualTo(Tier.SIMPLE);
        assertThat(d.reflectEnabled()).isFalse();
        assertThat(d.usesTools()).isTrue();
        assertThat(d.maxRounds()).isEqualTo(7);
        assertThat(d.reason()).contains("ambiguous dimension");
    }

    @Test
    void weekendWeekdayIsSimpleNoReflection() {
        RouteDecision d = router().route("Compare order counts on weekends and weekdays");
        assertThat(d.tier()).isEqualTo(Tier.SIMPLE);
        assertThat(d.reflectEnabled()).isFalse();
    }

    // ---------- SIMPLE: regular queries (no strict metric terms) ----------

    @Test
    void plainCountIsSimple() {
        RouteDecision d = router().route("How many users are there in total?");
        assertThat(d.tier()).isEqualTo(Tier.SIMPLE);
        assertThat(d.reflectEnabled()).isFalse();
    }

    @Test
    void listingIsSimple() {
        assertThat(router().route("List the latest 10 orders").tier()).isEqualTo(Tier.SIMPLE);
    }

    // ---------- CHITCHAT: short-circuit that needs three conditions ----------

    @Test
    void greetingIsChitchat() {
        RouteDecision d = router().route("Hello");
        assertThat(d.tier()).isEqualTo(Tier.CHITCHAT);
        assertThat(d.usesTools()).isFalse();
        assertThat(d.reflectEnabled()).isFalse();
    }

    @Test
    void metaQuestionIsChitchat() {
        assertThat(router().route("What can you do").tier()).isEqualTo(Tier.CHITCHAT);
    }

    @Test
    void chitchatWordButWithQuerySignalIsNotChitchat() {
        // Matches "hello" but has the query signal "how many": must not short-circuit to chit-chat (better to run tools than answer the wrong thing)
        RouteDecision d = router().route("Hello, how many orders are there in total?");
        assertThat(d.tier()).isNotEqualTo(Tier.CHITCHAT);
        assertThat(d.usesTools()).isTrue();
    }

    @Test
    void longChitchatWordedQuestionIsNotChitchat() {
        // Matches a chit-chat word but the question is long (a real question is mixed in): not chit-chat
        RouteDecision d = router().route("Hello there, I would like to know whether your system can really help me analyse our business data");
        assertThat(d.tier()).isNotEqualTo(Tier.CHITCHAT);
    }

    // ---------- Router off: falls back to COMPLEX + the global reflect switch (A/B baseline) ----------

    @Test
    void disabledRouterFallsBackToComplexWithGlobalReflect() {
        QuestionRouter r = router(false);
        // Even a greeting is COMPLEX + tools + global reflect(true) + global maxRounds(10) when the router is off
        RouteDecision d = r.route("Hello");
        assertThat(d.tier()).isEqualTo(Tier.COMPLEX);
        assertThat(d.usesTools()).isTrue();
        assertThat(d.reflectEnabled()).isTrue();
        assertThat(d.maxRounds()).isEqualTo(10);

        // Ambiguous-dimension questions fall back too when the router is off (the Critic applies again, as in the old behaviour)
        assertThat(r.route("Which city has the most orders?").reflectEnabled()).isTrue();
    }
}
