package org.learning.webhook.container;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

@Component
public class BeanInspector implements BeanPostProcessor {
    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName){
        System.out.println("inspected: " + beanName + " -> " + bean.getClass().getSimpleName());
        return bean; // hand back the same bean (could hand back a wrapper instead!)
    }
}
