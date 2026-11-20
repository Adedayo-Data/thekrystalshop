package com.kiosq.common.ratelimit;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Builds the single in-memory {@link LoginThrottle} from {@code kiosq.ratelimit.*}. */
@Configuration
public class LoginThrottleConfig {

    @Bean
    public LoginThrottle loginThrottle(RateLimitProperties props) {
        return new LoginThrottle(props.getLoginFailures().getMax(), props.getLoginFailures().getWindow(),
                props.getMaxBuckets(), props.getIdleEviction(), System::nanoTime);
    }
}
