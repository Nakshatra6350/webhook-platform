package org.learning.webhook.container;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** A tiny dependency-injection container: recipes, singletons, cycle detection, ordered shutdown. */
public final class MiniContainer implements AutoCloseable {

    private final Map<Class<?>, Function<MiniContainer, ?>> recipes = new HashMap<>();
    private final Map<Class<?>, Object> singletons = new HashMap<>();   // the "shelf"
    private final Set<Class<?>> inCreation = new LinkedHashSet<>();    // "currently cooking", in order
    private final Deque<Object> creationOrder = new ArrayDeque<>();     // for closing in reverse
    private boolean closed = false;

    /** Registers how to build a bean of the given type. */
    public <T> void register(Class<T> type, Function<MiniContainer, ? extends T> recipe) {
        ensureOpen();
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(recipe, "recipe");
        if (recipes.containsKey(type)) {
            throw new IllegalStateException("A recipe is already registered for " + type.getName());
        }
        recipes.put(type, recipe);
    }

    /** Returns the single shared bean of this type, building it (and its dependencies) on first use. */
    public <T> T get(Class<T> type) {
        ensureOpen();
        Objects.requireNonNull(type, "type");

        // a) already on the shelf
        if (singletons.containsKey(type)) {
            return type.cast(singletons.get(type));
        }

        // b) no recipe
        Function<MiniContainer, ?> recipe = recipes.get(type);
        if (recipe == null) {
            throw new IllegalStateException("No recipe registered for " + type.getName());
        }

        // c) already being built higher up the chain: a cycle
        if (inCreation.contains(type)) {
            throw new IllegalStateException("Circular dependency: " + chainEndingWith(type));
        }

        // d) build it; the recipe may call get(...) for its own dependencies
        inCreation.add(type);
        try {
            System.out.println("  ".repeat(inCreation.size() - 1) + "building " + type.getSimpleName() + "...");
            Object bean = recipe.apply(this);
            if (bean == null) {
                throw new IllegalStateException("Recipe for " + type.getName() + " returned null");
            }
            System.out.println("  ".repeat(inCreation.size() - 1) + "built " + type.getSimpleName());
            // e) put it on the shelf and remember the creation order
            singletons.put(type, bean);
            creationOrder.addLast(bean);
            return type.cast(bean);
        } finally {
            // f) never leave a type stuck "in creation", even if building failed
            inCreation.remove(type);
        }
    }

    /** Closes every AutoCloseable bean, most recently created first. One failure must not stop the rest. */
    @Override
    public void close() {
        if (closed) {
            return;                       // closing twice is harmless
        }
        closed = true;
        while (!creationOrder.isEmpty()) {
            Object bean = creationOrder.removeLast();
            if (bean instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception e) {
                    System.err.println("Failed to close " + bean.getClass().getName() + ": " + e);
                }
            }
        }
        singletons.clear();               // no dead beans left on the shelf
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("MiniContainer is closed");
        }
    }

    /** e.g. "Chicken -> Egg -> Chicken" */
    private String chainEndingWith(Class<?> type) {
        String chain = inCreation.stream()
                .map(Class::getSimpleName)
                .collect(Collectors.joining(" -> "));
        return chain + " -> " + type.getSimpleName();
    }
}