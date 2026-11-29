package mchorse.bbs_mod.utils.clips;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public class ClipData
{
    private Map<String, Object> map = new ConcurrentHashMap<>();

    public void clear()
    {
        this.map.clear();
    }

    public <T> T peek(String key)
    {
        return key == null ? null : (T) this.map.get(key);
    }

    public <T> T get(String key, Supplier<T> supplier)
    {
        if (key == null)
        {
            return null;
        }

        Object o = this.map.get(key);

        if (o == null && supplier != null)
        {
            o = supplier.get();

            if (o != null)
            {
                this.map.put(key, o);
            }
        }

        return (T) o;
    }
}