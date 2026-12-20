package net.minecraftforge.common.capabilities;

import java.lang.reflect.ParameterizedType;

// The standalone test JVM does not run Forge's CapabilityTokenSubclass transformer.
public abstract class CapabilityToken<T> {
    protected final String getType() {
        var token = (ParameterizedType) getClass().getGenericSuperclass();
        return ((Class<?>) token.getActualTypeArguments()[0]).getName().replace('.', '/');
    }
}
