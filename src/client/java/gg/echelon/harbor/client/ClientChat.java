package gg.echelon.harbor.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/** État client du chat Harbor : canal actif + taille, pilotés par les boutons
 *  de la barre de chat (ChatScreenMixin). */
public final class ClientChat {

    public static final String[] NAMES = {"GLOBAL", "CLAN", "PROCHE", "MP", "SYSTÈME"};
    // ⚠ ICONS et COLORS doivent avoir EXACTEMENT la longueur de NAMES : la
    // barre de chat boucle sur NAMES.length. SYSTÈME (5e canal) manquait ici.
    public static final String[] ICONS = {"🌐", "⚔", "📍", "✉", "⁞"};
    public static final int[] COLORS = {0x54C8E6, 0x5AE68C, 0xFFD060, 0xC88AFF, 0x8FA6B2};
    public static final String[] CMDS = {"global", "clan", "proche", "mp"};

    public static int channel = 0;

    /** canaux à messages non lus (surbrillance de l'onglet). */
    public static final boolean[] UNREAD = new boolean[NAMES.length];

    /** horodatage de la dernière mention du joueur local (overlay jaune du chat). */
    public static volatile long mentionAt = Long.MIN_VALUE;
    /** nb de lignes visuelles du message qui te mentionne (-1 = à calculer). */
    public static int mentionLines = -1;
    /** durée de l'overlay de mention (ms). */
    public static final long MENTION_MS = 4200;

    private ClientChat() {}

    public static boolean unread(int ch) { return ch >= 0 && ch < UNREAD.length && UNREAD[ch]; }

    // ── PILULES DE TAGS (badge de rang + tag de clan) ────────────────────────
    // Le serveur marque le segment « rang » (préfixe de grade + badge) et le
    // segment « clan » avec deux fontes dédiées (harbor:pill_rank / pill_clan),
    // visuellement identiques à smooth. On repère donc ces segments côté client
    // SANS parser du texte : on parcourt la ligne rendue (OrderedText) et on
    // relève, par fonte, la plage de caractères + la couleur. Les largeurs sont
    // mesurées avec la fonte smooth (mêmes providers → mêmes avances). Résultat
    // mémoïsé par OrderedText : zéro allocation par frame (recalcul seulement à
    // l'arrivée/au rebuild d'une ligne).

    public static final net.minecraft.util.Identifier PILL_RANK =
            net.minecraft.util.Identifier.of("harbor", "pill_rank");
    public static final net.minecraft.util.Identifier PILL_CLAN =
            net.minecraft.util.Identifier.of("harbor", "pill_clan");
    private static final net.minecraft.util.Identifier SMOOTH =
            net.minecraft.util.Identifier.of("harbor", "smooth");

    /** géométrie des pilules d'une ligne (px, dans le repère du chat, origine
     *  texte à x=0). {@code x0/x1} bornent le texte du segment. */
    public static final class Pills {
        public boolean rank, clan;
        public float rx0, rx1, cx0, cx1;
        public int rColor = 0xFFFFFF, cColor = 0x5AE68C;
    }

    private static final Pills NO_PILLS = new Pills();
    private static final java.util.IdentityHashMap<net.minecraft.text.OrderedText, Pills> PILL_CACHE =
            new java.util.IdentityHashMap<>();

    /** pilules de cette ligne (mémoïsé). Renvoie {@link #NO_PILLS} si aucune. */
    public static Pills pills(net.minecraft.client.font.TextRenderer tr,
                              net.minecraft.text.OrderedText line) {
        Pills c = PILL_CACHE.get(line);
        if (c != null) return c;
        if (PILL_CACHE.size() > 300) PILL_CACHE.clear();   // borne : lignes remplacées au rebuild
        Pills p = computePills(tr, line);
        PILL_CACHE.put(line, p);
        return p;
    }

    private static Pills computePills(net.minecraft.client.font.TextRenderer tr,
                                      net.minecraft.text.OrderedText line) {
        final StringBuilder sb = new StringBuilder();
        final int[] r = {-1, -1, 0xFFFFFF};    // start, end, color
        final int[] cl = {-1, -1, 0x5AE68C};
        line.accept((idx, style, cp) -> {
            int before = sb.length();
            sb.appendCodePoint(cp);
            var f = style.getFont();
            int col = style.getColor() != null ? style.getColor().getRgb() : 0xFFFFFF;
            if (PILL_RANK.equals(f)) {
                if (r[0] < 0) r[0] = before;
                r[1] = sb.length(); r[2] = col;
            } else if (PILL_CLAN.equals(f)) {
                if (cl[0] < 0) cl[0] = before;
                cl[1] = sb.length(); cl[2] = col;
            }
            return true;
        });
        if (r[0] < 0 && cl[0] < 0) return NO_PILLS;
        Pills p = new Pills();
        if (r[0] >= 0) {
            p.rank = true; p.rColor = r[2];
            p.rx0 = widthOf(tr, sb, r[0]); p.rx1 = widthOf(tr, sb, r[1]);
        }
        if (cl[0] >= 0) {
            p.clan = true; p.cColor = cl[2];
            p.cx0 = widthOf(tr, sb, cl[0]); p.cx1 = widthOf(tr, sb, cl[1]);
        }
        return p;
    }

    /** largeur du préfixe [0,k) mesurée avec la fonte smooth (avances égales à
     *  celles réellement rendues, pill_* partageant les mêmes providers). */
    private static float widthOf(net.minecraft.client.font.TextRenderer tr, StringBuilder sb, int k) {
        if (k <= 0) return 0f;
        return tr.getWidth(net.minecraft.text.Text.literal(sb.substring(0, k))
                .setStyle(net.minecraft.text.Style.EMPTY.withFont(SMOOTH)));
    }

    // ── HISTORIQUE PAR CANAL ─────────────────────────────────────────────────
    // Chaque message entrant est taggé d'après son icône serveur (🌐/⚔/📍) ;
    // -1 = système/MP, visible partout. Changer de canal rebâtit l'affichage
    // (une seule fois au switch — aucun coût par frame).

    /** un message reçu + son canal d'origine + son compteur de répétitions.
     *  {@code key} est le texte VISIBLE (jamais l'objet Text : deux Text au
     *  contenu identique ne sont pas equals de façon fiable si le style diffère). */
    public static final class Entry {
        final Text msg; final int tag; final String key;
        int count = 1; long at = System.currentTimeMillis();
        Entry(Text msg, int tag, String key) { this.msg = msg; this.tag = tag; this.key = key; }
        public Text msg() { return msg; }
        public int tag() { return tag; }
        public int count() { return count; }
    }

    private static final java.util.ArrayDeque<Entry> HISTORY = new java.util.ArrayDeque<>();
    private static final int MAX_HISTORY = 200;
    /** vrai pendant le replay du switch de canal (évite le re-stockage). */
    public static boolean replaying = false;

    /** horodatage du dernier message AFFICHÉ — pilote l'arrivée en douceur. */
    private static long lastShownMs = 0;
    private static final long SLIDE_MS = 170;

    /**
     * Décalage vertical de la pile de chat, en px GUI : une hauteur de ligne
     * juste après un message, puis retour à 0 en {@value #SLIDE_MS} ms.
     * Rendu seulement — aucune hitbox ne bouge.
     */
    public static float slideOffset(float lineHeight) {
        long dt = System.currentTimeMillis() - lastShownMs;
        if (dt >= SLIDE_MS || dt < 0) return 0f;
        float p = dt / (float) SLIDE_MS;
        p = 1 - (1 - p) * (1 - p);          // ease-out : rapide puis se pose
        return lineHeight * (1 - p);
    }

    /** appelé quand une ligne visible vient d'être ajoutée. */
    private static void markShown() { lastShownMs = System.currentTimeMillis(); }

    /** compteurs des entrées AFFICHÉES, index 0 = la plus récente (bas du chat).
     *  Rafraîchi uniquement à l'arrivée d'un message — jamais par frame. */
    public static final int[] TOP_COUNTS = new int[64];

    /** canal déduit du préfixe serveur, -1 si message hors canal. */
    public static int tagOf(Text msg) {
        String s = msg.getString();
        if (s.startsWith("🌐")) return 0;
        if (s.startsWith("⚔")) return 1;
        if (s.startsWith("📍")) return 2;
        if (s.startsWith("✉")) return 3;
        // CANAL SYSTÈME (4) : toute notification du serveur porte le liseré
        // « ⁞ » pose par Notify.system. Elles n'encombrent plus le canal des
        // joueurs — on les consulte quand on veut, l'onglet clignote sinon.
        if (s.startsWith("⁞")) return 4;
        return -1;
    }

    /** appelé par ChatHudMixin à chaque message. Renvoie faux si le message
     *  appartient à un autre canal (stocké mais pas affiché). */
    public static boolean onMessage(Text msg) {
        if (replaying) return true;
        ChatStack.load();
        int tag = tagOf(msg);
        String key = msg.getString();

        // ── REGROUPEMENT : même texte visible, même canal, fenêtre courte ──
        // On compare la chaîne complète (badge de rang + pseudo + contenu) :
        // pour un message de joueur cela vaut « même message DU MÊME joueur »,
        // et pour une ligne système (pas de pseudo) « même annonce ».
        Entry dup = ChatStack.enabled ? findDuplicate(key, tag) : null;
        if (dup != null) {
            dup.count++;
            dup.at = System.currentTimeMillis();
            ChatStack.flashAt = dup.at;
            // remonte l'entrée en bas de liste : sinon la répétition passe inaperçue
            HISTORY.remove(dup);
            HISTORY.addLast(dup);
            boolean shownDup = dup.tag == -1 || dup.tag == channel;
            if (shownDup) {
                mentionLines = -1;              // la géométrie du bas du chat a bougé
                rebuild();                      // pas par frame : seulement à la répétition
            } else if (dup.tag >= 0) {
                UNREAD[dup.tag] = true;
            }
            refreshCounts();
            // volontairement : ni son ni relance de l'overlay de mention — une
            // répétition ne doit pas re-sonner en boucle (anti-spam sonore).
            return false;                       // la ligne vanilla est annulée
        }

        HISTORY.addLast(new Entry(msg, tag, key));
        while (HISTORY.size() > MAX_HISTORY) HISTORY.removeFirst();
        refreshCounts();

        MinecraftClient c = MinecraftClient.getInstance();
        boolean shown = tag == -1 || tag == channel;
        // pas pendant un replay : rejouer 200 lignes au switch de canal
        // relancerait l'animation 200 fois pour un seul geste.
        if (shown && !replaying) markShown();

        // ── notification de mention (@Pseudo du joueur local) ──────────────
        if (!replaying && c.player != null) {
            String me = c.player.getGameProfile().getName();
            String plain = msg.getString();
            if (mentionsMe(plain, me)) {
                mentionAt = System.currentTimeMillis();
                mentionLines = -1;   // recalculé au premier rendu
                c.getSoundManager().play(net.minecraft.client.sound.PositionedSoundInstance.master(
                        net.minecraft.sound.SoundEvents.BLOCK_NOTE_BLOCK_BELL.value(), 1.5f, 0.9f));
            } else if (shown) {
                // un message plus récent est passé : la surbrillance n'est plus
                // en bas du chat, on l'éteint plutôt que de la mal placer
                mentionAt = Long.MIN_VALUE;
            }
        }

        // ── onglet non lu si le message arrive sur un AUTRE canal ──────────
        if (!replaying && tag >= 0 && tag != channel) {
            UNREAD[tag] = true;
            if (tag == 3 && c.player != null) {   // MP : son discret pour ne pas rater
                c.getSoundManager().play(net.minecraft.client.sound.PositionedSoundInstance.master(
                        net.minecraft.sound.SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(), 1.8f, 0.6f));
            }
        }
        return shown;
    }

    /** cherche un doublon parmi les {@link ChatStack#WINDOW} dernières entrées
     *  DU MÊME CANAL (jamais entre canaux) et pas trop vieilles. Fenêtre courte
     *  volontairement : remonter plus loin ferait sauter le chat. */
    /**
     * Les annonces d'événements ne se regroupent pas : un « ×2 » sur « LA
     * CHASSE — ÉVÉNEMENT DE CLAN ! » n'a aucun sens et donne l'impression d'un
     * bug. On ne regroupe que la parole des joueurs (messages de canal) et les
     * lignes d'information courantes.
     */
    private static boolean stackable(String key, int tag) {
        if (tag >= 0) return true;                    // message d'un joueur, dans un canal
        String s = key.replaceAll("§.", "");
        for (String mark : EVENT_MARKS) if (s.contains(mark)) return false;
        return true;
    }

    /** signatures des annonces diffusées (événements, votes, météo, nuits). */
    private static final String[] EVENT_MARKS = {
            "ÉVÉNEMENT", "EVENEMENT", "TERMINÉ", "TERMINE",
            "🗳", "🥇", "🥈", "🥉", "🐙", "🏴", "⚔", "🗡", "🎣", "🌾",
            "🔨", "⛏", "🍖", "✨", "🌑", "🌒", "🌕", "⛈", "🌊"};

    private static Entry findDuplicate(String key, int tag) {
        if (!stackable(key, tag)) return null;
        long now = System.currentTimeMillis();
        int seen = 0;
        for (java.util.Iterator<Entry> it = HISTORY.descendingIterator(); it.hasNext(); ) {
            Entry e = it.next();
            if (e.tag != tag) continue;               // le stack est par canal
            if (++seen > ChatStack.WINDOW) return null;
            if (now - e.at > ChatStack.WINDOW_MS) return null;
            if (e.key.equals(key)) return e;
        }
        return null;
    }

    /** recopie les compteurs des entrées affichées (0 = bas du chat). */
    private static void refreshCounts() {
        int i = 0;
        for (java.util.Iterator<Entry> it = HISTORY.descendingIterator();
             it.hasNext() && i < TOP_COUNTS.length; ) {
            Entry e = it.next();
            if (e.tag == -1 || e.tag == channel) TOP_COUNTS[i++] = e.count;
        }
        while (i < TOP_COUNTS.length) TOP_COUNTS[i++] = 1;
    }

    /** rebâtit l'affichage du ChatHud à partir de l'historique du canal actif. */
    private static void rebuild() {
        MinecraftClient c = MinecraftClient.getInstance();
        if (c.inGameHud == null) return;
        var hud = c.inGameHud.getChatHud();
        hud.clear(false);
        replaying = true;
        try {
            for (Entry e : HISTORY) {
                if (e.tag == -1 || e.tag == channel) hud.addMessage(e.msg);
            }
        } finally {
            replaying = false;
        }
    }

    /** "@Pseudo" présent dans le texte (insensible à la casse, borné mot). */
    private static boolean mentionsMe(String text, String me) {
        int from = 0;
        while (true) {
            int at = text.indexOf('@', from);
            if (at < 0 || at + 1 + me.length() > text.length()) return false;
            if (text.regionMatches(true, at + 1, me, 0, me.length())) {
                int after = at + 1 + me.length();
                // limite de mot : le caractère suivant n'est pas alphanumérique
                if (after >= text.length() || !Character.isLetterOrDigit(text.charAt(after))) return true;
            }
            from = at + 1;
        }
    }

    public static void select(int ch) {
        if (ch < 0 || ch >= NAMES.length) return;
        UNREAD[ch] = false;
        if (ch == channel) return;
        channel = ch;
        MinecraftClient c = MinecraftClient.getInstance();
        // SYSTÈME est un FILTRE LOCAL : pas de canal serveur correspondant,
        // donc pas de commande à envoyer (et CMDS n'a pas d'entrée pour lui).
        if (c.getNetworkHandler() != null && ch < CMDS.length) {
            c.getNetworkHandler().sendChatCommand("canal " + CMDS[ch]);
        }
        // rebâtit le chat : uniquement l'historique de CE canal (+ système)
        rebuild();
        refreshCounts();   // les badges ×N suivent le canal affiché
    }

    /** ajuste l'échelle du chat vanilla (messages) et la persiste. */
    public static void scale(double delta) {
        MinecraftClient c = MinecraftClient.getInstance();
        var opt = c.options.getChatScale();
        // l'option vanilla est validée sur [0;1] — au-delà, setValue serait ignoré
        double v = MathHelper.clamp(Math.round((opt.getValue() + delta) * 10.0) / 10.0, 0.4, 1.0);
        opt.setValue(v);
        c.options.write();
        if (c.inGameHud != null) {
            c.inGameHud.setOverlayMessage(
                    HarborUi.t("Taille du chat : " + Math.round(v * 100) + " %"), false);
        }
    }

    public static Text label(int ch) {
        return HarborUi.t(ICONS[ch] + " " + NAMES[ch]);
    }

    /** ajuste la HAUTEUR du chat ouvert (nb de lignes visibles) et la persiste. */
    public static void height(double delta) {
        MinecraftClient c = MinecraftClient.getInstance();
        var opt = c.options.getChatHeightFocused();
        double v = MathHelper.clamp(Math.round((opt.getValue() + delta) * 20.0) / 20.0, 0.2, 1.0);
        opt.setValue(v);
        c.options.write();
        if (c.inGameHud != null) {
            c.inGameHud.setOverlayMessage(
                    HarborUi.t("Hauteur du chat : " + Math.round(v * 100) + " %"), false);
        }
    }

    /** emojis sûrs (présents dans unifont — pas de tofu). */
    public static final String[] EMOJIS = {
            "☺", "☹", "❤", "★", "☠", "⚓", "⚔", "⚡",
            "☀", "☂", "❄", "♫", "✔", "✖", "☯", "⚙",
            "☘", "✉", "⚑", "♦", "☕", "✈", "☄", "☾",
    };
}
