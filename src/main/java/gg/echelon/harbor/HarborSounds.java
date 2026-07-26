package gg.echelon.harbor;

import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.sound.SoundEvent;
import net.minecraft.util.Identifier;

/** SFX de l'UI éditoriale (foley papier + clics feutrés). */
public final class HarborSounds {

    public static final SoundEvent UI_FOLDER_OPEN = register("ui.folder_open");
    public static final SoundEvent UI_TAB_SWITCH = register("ui.tab_switch");
    public static final SoundEvent UI_CLICK = register("ui.click");
    public static final SoundEvent UI_SELECT = register("ui.select");
    public static final SoundEvent UI_REWARD = register("ui.reward");
    public static final SoundEvent VOICE_JOIN = register("voice.join");
    public static final SoundEvent VOICE_LEAVE = register("voice.leave");
    public static final SoundEvent VOICE_MIC_ON = register("voice.mic_on");
    public static final SoundEvent VOICE_MIC_OFF = register("voice.mic_off");

    private HarborSounds() {}

    private static SoundEvent register(String name) {
        Identifier id = Identifier.of("harbor", name);
        return Registry.register(Registries.SOUND_EVENT, id, SoundEvent.of(id));
    }

    /** force le chargement de la classe (enregistrement des sons). */
    public static void init() {}
}
