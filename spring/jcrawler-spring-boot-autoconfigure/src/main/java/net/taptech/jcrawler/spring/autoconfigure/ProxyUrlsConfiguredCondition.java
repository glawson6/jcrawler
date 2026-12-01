package net.taptech.jcrawler.spring.autoconfigure;

import org.springframework.boot.autoconfigure.condition.ConditionMessage;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.util.List;

/** Matches when {@code jcrawler.proxy-urls} binds to a non-empty list (comma-separated or indexed form). */
final class ProxyUrlsConfiguredCondition extends SpringBootCondition {

    static final String PROPERTY = "jcrawler.proxy-urls";

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        List<String> urls = Binder.get(context.getEnvironment()).bind(PROPERTY, Bindable.listOf(String.class)).orElse(List.of());
        ConditionMessage.Builder message = ConditionMessage.forCondition("jcrawler proxy urls");
        if (urls.isEmpty()) {
            return ConditionOutcome.noMatch(message.didNotFind("property").items(PROPERTY));
        }
        return ConditionOutcome.match(message.found("proxy url", "proxy urls").items(urls));
    }
}
