package mchorse.bbs_mod.ui.forms;

import mchorse.bbs_mod.forms.forms.ModelForm;
import mchorse.bbs_mod.ui.framework.UIContext;

public class ModelThumbnailCache
{
    public static boolean hasReadyThumbnail(String modelId)
    {
        return false;
    }

    public static boolean isPlainDefaultModelForm(ModelForm form)
    {
        return false;
    }

    public static boolean tryRender(ModelForm form, UIContext context, int x1, int y1, int x2, int y2, boolean priority, boolean activelyScrolling)
    {
        return false;
    }

    public static void invalidate(String modelId)
    {}

    public static void invalidateFolder(String prefix)
    {}

    public static void invalidateAll()
    {}
}
