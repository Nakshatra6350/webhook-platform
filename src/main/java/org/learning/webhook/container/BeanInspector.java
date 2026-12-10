package org.learning.webhook.container;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class BeanInspector implements BeanPostProcessor {
    private final boolean enabled;

    public BeanInspector(Environment env) {
        this.enabled = env.getProperty("debug.beans", Boolean.class, false);
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (enabled) {
            System.out.println("inspected: " + beanName + " -> " + bean.getClass().getSimpleName());
        }
        return bean; // hand back the same bean (could hand back a wrapper instead!)
    }
}
