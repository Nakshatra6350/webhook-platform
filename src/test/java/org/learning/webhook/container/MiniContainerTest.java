package org.learning.webhook.container;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiniContainerTest {

    // tiny "beans" used only by these tests
    record Engine() { }
    record Car(Engine engine) { }
    record Chicken(Egg egg) { }
    record Egg(Chicken chicken) { }

    @Test
    void returnsTheSameInstanceEveryTime() {
        MiniContainer container = new MiniContainer();
        container.register(Engine.class, c -> new Engine());

        assertSame(container.get(Engine.class), container.get(Engine.class));
    }

    @Test
    void buildsDependenciesFirstWhateverTheRegistrationOrder() {
        List<String> built = new ArrayList<>();
        MiniContainer container = new MiniContainer();
        // registered "backwards" on purpose: Car before Engine
        container.register(Car.class, c -> {
            Car car = new Car(c.get(Engine.class));
            built.add("car");
            return car;
        });
        container.register(Engine.class, c -> {
            built.add("engine");
            return new Engine();
        });

        Car car = container.get(Car.class);

        assertEquals(List.of("engine", "car"), built);
        assertSame(container.get(Engine.class), car.engine());   // the car got the shared engine
    }

    @Test
    void doesNotBuildAnythingUntilAsked() {
        List<String> built = new ArrayList<>();
        MiniContainer container = new MiniContainer();
        container.register(Engine.class, c -> {
            built.add("engine");
            return new Engine();
        });

        assertEquals(List.of(), built);   // lazy: nothing built yet
    }

    @Test
    void failsClearlyWhenThereIsNoRecipe() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> new MiniContainer().get(Engine.class));

        assertTrue(e.getMessage().contains("Engine"), "message should name the missing type: " + e.getMessage());
    }

    @Test
    void rejectsRegisteringTheSameTypeTwice() {
        MiniContainer container = new MiniContainer();
        container.register(Engine.class, c -> new Engine());

        assertThrows(IllegalStateException.class,
                () -> container.register(Engine.class, c -> new Engine()));
    }

    @Test
    void detectsCircularDependencies() {
        MiniContainer container = new MiniContainer();
        container.register(Chicken.class, c -> new Chicken(c.get(Egg.class)));
        container.register(Egg.class, c -> new Egg(c.get(Chicken.class)));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> container.get(Chicken.class));

        assertTrue(e.getMessage().toLowerCase().contains("circular"), "got: " + e.getMessage());
    }

    @Test
    void closesBeansInReverseCreationOrder() {
        List<String> log = new ArrayList<>();

        class Pool implements AutoCloseable {
            @Override public void close() { log.add("close pool"); }
        }
        class Service implements AutoCloseable {
            Service(Pool pool) { }
            @Override public void close() { log.add("close service"); }
        }

        try (MiniContainer container = new MiniContainer()) {
            container.register(Pool.class, c -> new Pool());
            container.register(Service.class, c -> new Service(c.get(Pool.class)));
            container.get(Service.class);          // builds Pool first, then Service
        }                                          // close() runs here

        assertEquals(List.of("close service", "close pool"), log);
    }

    @Test
    void rejectsARecipeThatReturnsNull() {
        MiniContainer container = new MiniContainer();
        container.register(Engine.class, c -> null);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> container.get(Engine.class));

        assertTrue(e.getMessage().contains("returned null"), "got: " + e.getMessage());
    }

    @Test
    void refusesToHandOutBeansAfterClose() {
        MiniContainer container = new MiniContainer();
        container.register(Engine.class, c -> new Engine());
        container.get(Engine.class);

        container.close();

        assertThrows(IllegalStateException.class, () -> container.get(Engine.class));
    }
}