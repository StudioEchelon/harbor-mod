package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.ChatBarButton;
import gg.echelon.harbor.client.ClientChat;
import gg.echelon.harbor.client.HarborUi;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Barre Harbor au-dessus du champ de chat : canaux en boutons + taille A−/A+. */
@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin extends Screen {

    protected ChatScreenMixin(Text title) { super(title); }

    /** un clic sur un bouton de la barre ne doit jamais voler le focus du champ
     *  de saisie — sinon on ne peut plus écrire. */
    @Override
    public void setFocused(net.minecraft.client.gui.Element focused) {
        if (focused instanceof ChatBarButton) return;
        if (focused instanceof gg.echelon.harbor.client.ColorSwatchButton) return;
        super.setFocused(focused);
    }

    /** le rectangle noir du champ de saisie devient une pilule nuit grainy. */
    @org.spongepowered.asm.mixin.injection.Redirect(method = "render",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/DrawContext;fill(IIIII)V", ordinal = 0))
    private void harbor$inputPill(net.minecraft.client.gui.DrawContext ctx,
                                  int x1, int y1, int x2, int y2, int color) {
        float h = y2 - y1 + 2;
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, x1, y1 - 1, x2 - x1, h, 6,
                0xE00D161E, 0, 0, 0.07f);
        gg.echelon.harbor.client.HarborShaders.outline(ctx, x1, y1 - 1, x2 - x1, h, 6,
                1.1f, 0x30FFFFFF);
    }

    @org.spongepowered.asm.mixin.Shadow
    protected net.minecraft.client.gui.widget.TextFieldWidget chatField;

    @org.spongepowered.asm.mixin.Unique
    private final java.util.List<ChatBarButton> harbor$emojiButtons = new java.util.ArrayList<>();
    @org.spongepowered.asm.mixin.Unique
    private boolean harbor$emojiOpen = false;
    // ── PANNEAU DE RÉGLAGES (bouton ⚙) ───────────────────────────────────────
    // Regroupe la taille du texte ET l'activation du redimensionnement souris.
    // Avant : A−/A+ nus dans la barre + poignées de drag dessinées en
    // permanence. Les deux réglages se touchent une fois — ils vivent
    // maintenant derrière le ⚙, et les poignées ne s'affichent que si le
    // joueur a explicitement activé le mode souris.
    @org.spongepowered.asm.mixin.Unique
    private final java.util.List<net.minecraft.client.gui.widget.ClickableWidget> harbor$settings =
            new java.util.ArrayList<>();
    @org.spongepowered.asm.mixin.Unique
    private boolean harbor$sizeOpen = false;
    @org.spongepowered.asm.mixin.Unique
    private float[] harbor$settingsBox = new float[4];

    @org.spongepowered.asm.mixin.Unique
    private void harbor$toggleSize() {
        harbor$sizeOpen = !harbor$sizeOpen;
        for (var b : harbor$settings) b.visible = harbor$sizeOpen;
        if (harbor$sizeOpen) {
            harbor$setPalette(false);
            gg.echelon.harbor.client.EmojiPicker.close();
            harbor$emojiOpen = false;
        } else if (chatField != null) {
            setFocused(chatField);
            chatField.setFocused(true);
        }
    }

    /** construit le panneau ⚙, ancré au-dessus de la barre. */
    @org.spongepowered.asm.mixin.Unique
    private void harbor$initSettings(int barX, int barY) {
        harbor$settings.clear();
        harbor$sizeOpen = false;
        final int pw = 188, ph = 74;
        int px = net.minecraft.util.math.MathHelper.clamp(barX - 6, 2, Math.max(2, this.width - pw - 2));
        int py = barY - 8 - ph;
        harbor$settingsBox = new float[]{px, py, pw, ph};

        // rangée 1 : taille du texte
        harbor$add(new ChatBarButton(px + pw - 52, py + 20, 20, 14, HarborUi.t("A−"), HarborUi.DIM,
                () -> ClientChat.scale(-0.1), () -> false));
        harbor$add(new ChatBarButton(px + pw - 28, py + 20, 20, 14, HarborUi.t("A+"), HarborUi.DIM,
                () -> ClientChat.scale(+0.1), () -> false));

        // rangée 2 : interrupteur du redimensionnement souris
        harbor$add(new ChatBarButton(px + pw - 52, py + 38, 44, 14,
                HarborUi.t("⇔"), 0x5AE68C,
                () -> {
                    gg.echelon.harbor.client.ChatLayout.mouseResize =
                            !gg.echelon.harbor.client.ChatLayout.mouseResize;
                    gg.echelon.harbor.client.ChatLayout.save();
                },
                () -> gg.echelon.harbor.client.ChatLayout.mouseResize));

        // rangée 3 : remise à zéro position + taille
        harbor$add(new ChatBarButton(px + 6, py + 56, pw - 12, 14,
                Text.translatable("harbor.chat.settings.reset").setStyle(HarborUi.FONT),
                HarborUi.DIM,
                () -> {
                    gg.echelon.harbor.client.ChatLayout.offX = 0;
                    gg.echelon.harbor.client.ChatLayout.offY = 0;
                    this.client.options.getChatWidth().setValue(1.0);
                    this.client.options.getChatHeightFocused().setValue(1.0);
                    this.client.options.getChatScale().setValue(1.0);
                    this.client.options.write();
                    gg.echelon.harbor.client.ChatLayout.save();
                },
                () -> false));
    }

    @org.spongepowered.asm.mixin.Unique
    private void harbor$add(ChatBarButton b) {
        b.visible = false;
        harbor$settings.add(b);
        addDrawableChild(b);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void harbor$chatBar(CallbackInfo ci) {
        int y = this.height - 32, h = 14, x = 2;
        for (int i = 0; i < ClientChat.NAMES.length; i++) {
            final int ch = i;
            Text label = ClientChat.label(i);
            int w = 10 + this.textRenderer.getWidth(label);
            addDrawableChild(new ChatBarButton(x, y, w, h, label, ClientChat.COLORS[i],
                    () -> ClientChat.select(ch), () -> ClientChat.channel == ch)
                    .withUnread(() -> ClientChat.unread(ch)));
            x += w + 3;
        }
        // RÉGLAGES : un seul bouton ⚙ qui ouvre le panneau (taille du texte +
        // redimensionnement souris + réinitialisation).
        x += 5;
        addDrawableChild(new ChatBarButton(x, y, 18, h, HarborUi.t("⚙"), HarborUi.DIM,
                this::harbor$toggleSize, () -> harbor$sizeOpen));
        harbor$initSettings(x, y);
        // emojis : bouton ☺ → sélecteur ancré à droite de l'écran
        x += 22;
        addDrawableChild(new ChatBarButton(x, y, 18, h, HarborUi.t("☺"), 0xFFD060,
                this::harbor$toggleEmojis, () -> harbor$emojiOpen));
        // La mini-grille de 24 boutons a laisse place au SELECTEUR COMPLET
        // (EmojiPicker) : 241 emoji classes par familles, defilement, insertion
        // au curseur. Il se dessine par-dessus le chat sans lui voler le focus.
        harbor$emojiButtons.clear();
        harbor$emojiOpen = false;
        gg.echelon.harbor.client.EmojiPicker.close();
        harbor$initPalette(y, h, x + 22);
    }

    @org.spongepowered.asm.mixin.Unique
    private void harbor$toggleEmojis() {
        gg.echelon.harbor.client.EmojiPicker.toggle();
        harbor$emojiOpen = gg.echelon.harbor.client.EmojiPicker.isOpen();
        if (harbor$emojiOpen) harbor$setPalette(false);
    }

    // ══ TEXTE RICHE : SÉLECTION + PALETTE DE COULEURS ════════════════════════
    // Le joueur sélectionne une portion (Maj+flèches, Ctrl+A, clic-glisser,
    // double-clic — tout ça est déjà géré par TextFieldWidget), une pastille
    // couleur apparaît dans la barre, et un clic sur une teinte colore la
    // sélection. Les couleurs sont visibles PENDANT la frappe (WYSIWYG) via
    // setRenderTextProvider, et envoyées au serveur en intervalles.

    @org.spongepowered.asm.mixin.Unique
    private final java.util.List<gg.echelon.harbor.client.ColorSwatchButton> harbor$swatches =
            new java.util.ArrayList<>();
    @org.spongepowered.asm.mixin.Unique private ChatBarButton harbor$paletteBtn;
    @org.spongepowered.asm.mixin.Unique private boolean harbor$paletteOpen = false;
    @org.spongepowered.asm.mixin.Unique
    private net.minecraft.client.gui.widget.TextFieldWidget harbor$hexField;
    @org.spongepowered.asm.mixin.Unique private int harbor$selA = 0, harbor$selB = 0;
    @org.spongepowered.asm.mixin.Unique private float[] harbor$paletteBox = new float[4];

    @org.spongepowered.asm.mixin.Unique
    private void harbor$initPalette(int barY, int barH, int barX) {
        harbor$swatches.clear();
        harbor$paletteOpen = false;
        if (chatField != null) {
            // init() est rejoué au redimensionnement de la fenêtre : on ne remet
            // à zéro que sur une vraie ouverture (champ vide), sinon on garderait
            // le texte mais on perdrait ses couleurs.
            if (chatField.getText().isEmpty()) gg.echelon.harbor.client.ChatColors.reset();
            // WYSIWYG : le champ de saisie rend lui-même ses couleurs
            chatField.setRenderTextProvider((sub, first) ->
                    gg.echelon.harbor.client.ChatColors.render(sub, first));
            gg.echelon.harbor.client.ChatColors.sync(chatField.getText());
        } else {
            gg.echelon.harbor.client.ChatColors.reset();
        }

        // bouton pastille dans la barre (apparaît dès qu'il y a une sélection)
        harbor$paletteBtn = new ChatBarButton(barX, barY, 18, barH,
                gg.echelon.harbor.client.HarborUi.t("●"), 0x5AE68C,
                () -> harbor$setPalette(!harbor$paletteOpen), () -> harbor$paletteOpen);
        harbor$paletteBtn.visible = false;
        addDrawableChild(harbor$paletteBtn);

        // panneau : 2 rangées de 10 pastilles + rangée « effacer » / hex
        int cols = 10, sw = 12, gap = 3, cell = sw + gap;
        int panelW = cols * cell + 6;
        int rows = (gg.echelon.harbor.client.ChatColors.PALETTE.length + cols - 1) / cols;
        int panelH = rows * cell + 20;
        int px = 2, py = barY - 8 - panelH;
        harbor$paletteBox = new float[]{px, py, panelW, panelH};

        for (int i = 0; i < gg.echelon.harbor.client.ChatColors.PALETTE.length; i++) {
            int rgb = gg.echelon.harbor.client.ChatColors.PALETTE[i];
            var b = new gg.echelon.harbor.client.ColorSwatchButton(
                    px + 3 + (i % cols) * cell, py + 3 + (i / cols) * cell, sw, rgb, false,
                    this::harbor$applyColor);
            b.visible = false;
            harbor$swatches.add(b);
            addDrawableChild(b);
        }
        // pastille « effacer la couleur »
        int lastY = py + 3 + rows * cell;
        var eraser = new gg.echelon.harbor.client.ColorSwatchButton(px + 3, lastY, sw, 0, true,
                rgb -> harbor$clearColor());
        eraser.visible = false;
        harbor$swatches.add(eraser);
        addDrawableChild(eraser);

        // saisie hex libre (#RRGGBB) : Entrée applique, Échap revient au chat
        harbor$hexField = new net.minecraft.client.gui.widget.TextFieldWidget(
                this.textRenderer, px + 3 + cell + 2, lastY, 60, sw,
                Text.translatable("harbor.chat.color.hex")
                        .setStyle(gg.echelon.harbor.client.HarborUi.FONT));
        harbor$hexField.setMaxLength(7);
        harbor$hexField.setDrawsBackground(false);
        harbor$hexField.setPlaceholder(Text.translatable("harbor.chat.color.hex")
                .setStyle(gg.echelon.harbor.client.HarborUi.FONT));
        harbor$hexField.visible = false;
        addDrawableChild(harbor$hexField);
    }

    @org.spongepowered.asm.mixin.Unique
    private void harbor$setPalette(boolean open) {
        harbor$paletteOpen = open;
        for (var b : harbor$swatches) b.visible = open;
        if (harbor$hexField != null) harbor$hexField.visible = open;
        if (open) {
            harbor$emojiOpen = false;
            for (ChatBarButton b : harbor$emojiButtons) b.visible = false;
        } else if (chatField != null) {
            setFocused(chatField);
            chatField.setFocused(true);
        }
    }

    /** applique la couleur à la sélection mémorisée, puis rend la main au chat. */
    @org.spongepowered.asm.mixin.Unique
    private void harbor$applyColor(int rgb) {
        if (!gg.echelon.harbor.client.ChatColors.allowed) return;
        gg.echelon.harbor.client.ChatColors.apply(harbor$selA, harbor$selB, rgb);
        if (chatField != null) { setFocused(chatField); chatField.setFocused(true); }
    }

    @org.spongepowered.asm.mixin.Unique
    private void harbor$clearColor() {
        gg.echelon.harbor.client.ChatColors.clear(harbor$selA, harbor$selB);
        if (chatField != null) { setFocused(chatField); chatField.setFocused(true); }
    }

    /** applique le hex tapé dans le champ libre (#RRGGBB ou RRGGBB). */
    @org.spongepowered.asm.mixin.Unique
    private void harbor$applyHex() {
        if (harbor$hexField == null) return;
        String s = harbor$hexField.getText().trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() == 6) {
            try {
                harbor$applyColor(Integer.parseInt(s, 16));
            } catch (NumberFormatException ignored) { }
        }
        if (chatField != null) { setFocused(chatField); chatField.setFocused(true); }
    }

    /** synchronise le modèle de couleurs + la sélection courante, chaque frame. */
    @Inject(method = "render", at = @At("HEAD"))
    private void harbor$syncColors(net.minecraft.client.gui.DrawContext ctx,
                                   int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (chatField == null) return;
        // 1) intervalles réalignés sur le texte (insertion/suppression au milieu)
        gg.echelon.harbor.client.ChatColors.sync(chatField.getText());
        // 2) sélection mémorisée tant que le champ de chat a le focus — cliquer
        //    une pastille ne doit pas la perdre
        if (chatField.isFocused()) {
            var acc = (TextFieldWidgetAccessor) chatField;
            int a = acc.harbor$selectionStart(), b = acc.harbor$selectionEnd();
            harbor$selA = Math.min(a, b);
            harbor$selB = Math.max(a, b);
        }
        boolean hasSel = harbor$selB > harbor$selA;
        // 3) la pastille n'apparaît que si le joueur a le droit ET une sélection
        if (harbor$paletteBtn != null) {
            boolean show = gg.echelon.harbor.client.ChatColors.allowed && (hasSel || harbor$paletteOpen);
            harbor$paletteBtn.visible = show;
            if (!show && harbor$paletteOpen) harbor$setPalette(false);
        }
    }

    /** Ctrl+K ouvre la palette ; Tab complète une mention @pseudo ;
     *  Entrée/Échap dans le champ hex ne doivent pas envoyer le message. */
    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void harbor$colorKeys(int keyCode, int scanCode, int modifiers,
                                  org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        // champ hex actif : il capte Entrée et Échap
        if (harbor$hexField != null && harbor$hexField.visible && harbor$hexField.isFocused()) {
            if (keyCode == 257 || keyCode == 335) { harbor$applyHex(); cir.setReturnValue(true); return; }
            if (keyCode == 256) {
                if (chatField != null) { setFocused(chatField); chatField.setFocused(true); }
                cir.setReturnValue(true);
                return;
            }
            return;
        }
        // Ctrl+K : raccourci palette (le bouton pastille reste la voie découvrable)
        if (keyCode == 75 && net.minecraft.client.gui.screen.Screen.hasControlDown()) {
            if (gg.echelon.harbor.client.ChatColors.allowed) harbor$setPalette(!harbor$paletteOpen);
            else if (this.client != null) {
                this.client.inGameHud.setOverlayMessage(
                        Text.translatable("harbor.chat.color.locked"), false);
            }
            cir.setReturnValue(true);
            return;
        }
        // Tab : autocomplétion de mention @pseudo
        if (keyCode == 258 && chatField != null && chatField.isFocused()
                && harbor$completeMention()) {
            cir.setReturnValue(true);
        }
    }

    /** complète "@par" en "@Partenaire " d'après les joueurs connectés. */
    @org.spongepowered.asm.mixin.Unique
    private boolean harbor$completeMention() {
        if (this.client == null || this.client.getNetworkHandler() == null) return false;
        String text = chatField.getText();
        int cur = chatField.getCursor();
        if (cur <= 0 || cur > text.length()) return false;
        int at = text.lastIndexOf('@', cur - 1);
        if (at < 0) return false;
        String partial = text.substring(at + 1, cur);
        if (partial.length() > 16) return false;
        for (int i = at + 1; i < cur; i++) {
            char c = text.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_') return false;
        }
        String best = null;
        for (var e : this.client.getNetworkHandler().getPlayerList()) {
            String n = e.getProfile().getName();
            if (n.regionMatches(true, 0, partial, 0, partial.length())
                    && (best == null || n.compareToIgnoreCase(best) < 0)) {
                best = n;
            }
        }
        if (best == null || best.equals(partial)) return false;
        chatField.setSelectionStart(at + 1);
        chatField.setSelectionEnd(cur);
        chatField.write(best + " ");
        return true;
    }

    /** à l'envoi : les intervalles partent JUSTE AVANT le message de chat. */
    @Inject(method = "sendMessage", at = @At("HEAD"))
    private void harbor$sendRuns(String text, boolean addToHistory, CallbackInfo ci) {
        if (this.client != null && this.client.getNetworkHandler() != null
                && gg.echelon.harbor.client.ChatColors.allowed
                && gg.echelon.harbor.client.ChatColors.hasColors()
                && text != null && !text.trim().startsWith("/")) {
            String runs = gg.echelon.harbor.client.ChatColors.encodeFor(text);
            if (!runs.isEmpty()) {
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
                        new gg.echelon.harbor.network.ChatRunsPayload(runs));
            }
        }
        gg.echelon.harbor.client.ChatColors.reset();
    }

    /** fond du panneau de palette (SDF) + libellés, dessiné sous les pastilles. */
    @Inject(method = "render", at = @At("TAIL"))
    private void harbor$paletteChrome(net.minecraft.client.gui.DrawContext ctx,
                                      int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (!harbor$paletteOpen) return;
        float[] p = harbor$paletteBox;
        gg.echelon.harbor.client.HarborShaders.shadow(ctx, p[0], p[1] + 2, p[2], p[3], 8, 5f, 0x66040A0F);
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, p[0], p[1], p[2], p[3], 8,
                0xF00D161E, 0, 0, 0.07f);
        gg.echelon.harbor.client.HarborShaders.outline(ctx, p[0], p[1], p[2], p[3], 8, 1.1f, 0x405AE68C);
        // les pastilles sont des enfants : re-dessinées par-dessus le panneau
        for (var b : harbor$swatches) b.render(ctx, mouseX, mouseY, delta);
        if (harbor$hexField != null && harbor$hexField.visible) {
            harbor$hexField.render(ctx, mouseX, mouseY, delta);
        }
    }

    /** fond + libellés du panneau ⚙, dessinés sous ses boutons. */
    @Inject(method = "render", at = @At("TAIL"))
    private void harbor$settingsChrome(net.minecraft.client.gui.DrawContext ctx,
                                       int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (!harbor$sizeOpen) return;
        float[] p = harbor$settingsBox;
        gg.echelon.harbor.client.HarborShaders.shadow(ctx, p[0], p[1] + 2, p[2], p[3], 8, 5f, 0x66040A0F);
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, p[0], p[1], p[2], p[3], 8,
                0xF00D161E, 0, 0, 0.07f);
        gg.echelon.harbor.client.HarborShaders.outline(ctx, p[0], p[1], p[2], p[3], 8, 1.1f, 0x405AE68C);
        ctx.draw();

        int x = (int) p[0] + 8, y = (int) p[1];
        ctx.drawText(this.textRenderer,
                Text.translatable("harbor.chat.settings").setStyle(HarborUi.FONT),
                x, y + 6, 0x5AE68C, false);
        ctx.drawText(this.textRenderer,
                Text.translatable("harbor.chat.settings.size").setStyle(HarborUi.FONT),
                x, y + 24, 0xC8D4DE, false);
        // valeur courante : sans elle, A−/A+ agit à l'aveugle
        int pct = (int) Math.round(this.client.options.getChatScale().getValue() * 100);
        ctx.drawText(this.textRenderer, HarborUi.t(pct + "%"),
                (int) (p[0] + p[2]) - 84, y + 24, 0x8FA6B2, false);
        ctx.drawText(this.textRenderer,
                Text.translatable("harbor.chat.settings.mouse").setStyle(HarborUi.FONT),
                x, y + 42, 0xC8D4DE, false);

        for (var b : harbor$settings) b.render(ctx, mouseX, mouseY, delta);
    }

    /** panneau d'emoji : dessine APRES tout le reste du chat. */
    @Inject(method = "render", at = @At("TAIL"))
    private void harbor$emojiPanel(net.minecraft.client.gui.DrawContext ctx,
                                   int mouseX, int mouseY, float delta, CallbackInfo ci) {
        gg.echelon.harbor.client.EmojiPicker.render(ctx, this.textRenderer, this.width, this.height, mouseX, mouseY);
    }

    // ── DÉPLACEMENT / REDIMENSIONNEMENT DIRECT DU CHAT ───────────────────────
    // Le joueur attrape la poignée de bordure (haut du panneau) pour déplacer
    // le chat, ou le coin bas-droit pour le redimensionner (largeur ET hauteur).
    // Persisté par ChatLayout (config/harbor-chat.json).

    // 0 rien, 1 déplacer, 2 largeur, 3 hauteur, 4 les deux (coin)
    @org.spongepowered.asm.mixin.Unique private int harbor$drag = 0;
    @org.spongepowered.asm.mixin.Unique private double harbor$dragX, harbor$dragY;
    @org.spongepowered.asm.mixin.Unique private float harbor$startOffX, harbor$startOffY;
    @org.spongepowered.asm.mixin.Unique private float harbor$startW, harbor$startH;

    /** hauteur de ligne du chat (ChatHud.getLineHeight est private). */
    @org.spongepowered.asm.mixin.Unique
    private int harbor$lineHeight() {
        return (int) (9.0 * (this.client.options.getChatLineSpacing().getValue() + 1.0));
    }

    /** géométrie courante du panneau : {x, bottom, w, h} en px GUI. */
    @org.spongepowered.asm.mixin.Unique
    private float[] harbor$panel() {
        var hud = this.client.inGameHud.getChatHud();
        float scale = (float) hud.getChatScale();
        float w = hud.getWidth() * scale + 8;
        float h = hud.getVisibleLineCount() * harbor$lineHeight() * scale + 8;
        return new float[]{2 + gg.echelon.harbor.client.ChatLayout.offX,
                this.height - 40 + gg.echelon.harbor.client.ChatLayout.offY, w, h};
    }

    /**
     * Zone de préhension sous la souris, avec priorités : coin (les deux) >
     * poignée de déplacement (pilule centrée sur le bord haut) > bord haut
     * (hauteur) > bord droit (largeur). Marges généreuses (4-6 px) pour être
     * faciles à attraper.
     */
    @org.spongepowered.asm.mixin.Unique
    private int harbor$zone(double mx, double my, float[] p) {
        float top = p[1] - p[3], right = p[0] + p[2];
        boolean nearRight = Math.abs(mx - right) <= 5 && my >= top - 3 && my <= p[1] + 3;
        boolean nearTop = Math.abs(my - top) <= 5 && mx >= p[0] - 3 && mx <= right + 3;
        if (nearTop && nearRight) return 4;                 // coin haut-droit
        float gw = Math.min(40f, p[2] * 0.4f);
        float gx0 = p[0] + p[2] / 2 - gw / 2, gx1 = p[0] + p[2] / 2 + gw / 2;
        if (Math.abs(my - top) <= 6 && mx >= gx0 && mx <= gx1) return 1;   // poignée move
        if (nearTop) return 3;                              // bord haut = hauteur
        if (nearRight) return 2;                            // bord droit = largeur
        return 0;
    }

    /** applique une largeur voulue (px GUI du panneau) aux options vanilla,
     *  bornée à l'écran et à un minimum lisible. */
    @org.spongepowered.asm.mixin.Unique
    private void harbor$applyWidth(float newWpx) {
        var hud = this.client.inGameHud.getChatHud();
        float scale = (float) hud.getChatScale();
        float x = 2 + gg.echelon.harbor.client.ChatLayout.offX;
        float maxWpx = this.client.getWindow().getScaledWidth() - x - 4;
        newWpx = net.minecraft.util.math.MathHelper.clamp(newWpx, 60f, Math.max(60f, maxWpx));
        double wOpt = (((newWpx - 8) / scale) - 40) / 280.0;
        this.client.options.getChatWidth().setValue(net.minecraft.util.math.MathHelper.clamp(wOpt, 0.0, 1.0));
    }

    /** applique une hauteur voulue (px GUI du panneau) : le bas reste ancré,
     *  le nombre de lignes visibles suit. Bornée au haut de l'écran + minimum. */
    @org.spongepowered.asm.mixin.Unique
    private void harbor$applyHeight(float newHpx) {
        var hud = this.client.inGameHud.getChatHud();
        float scale = (float) hud.getChatScale();
        float bottom = this.height - 40 + gg.echelon.harbor.client.ChatLayout.offY;
        float minHpx = 2 * harbor$lineHeight() * scale + 8;
        float maxHpx = bottom - 4;
        newHpx = net.minecraft.util.math.MathHelper.clamp(newHpx, minHpx, Math.max(minHpx, maxHpx));
        double hOpt = (((newHpx - 8) / scale) - 20) / 160.0;
        hOpt = net.minecraft.util.math.MathHelper.clamp(hOpt, 0.0, 1.0);
        this.client.options.getChatHeightFocused().setValue(hOpt);
        // chat fermé : suit modérément (jamais envahissant)
        this.client.options.getChatHeightUnfocused()
                .setValue(net.minecraft.util.math.MathHelper.clamp(hOpt, 0.0, 0.45));
    }

    /** molette : le sélecteur d'emoji défile s'il est survolé. */
    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void harbor$emojiScroll(double mx, double my, double hAmount, double vAmount,
                                    org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (gg.echelon.harbor.client.EmojiPicker.scroll(mx, my, vAmount, this.width, this.height)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void harbor$grab(double mx, double my, int button,
                             org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
        if (button != 0) return;
        // SELECTEUR D'EMOJI : prioritaire, sinon un clic dedans deplacerait le chat
        String picked = gg.echelon.harbor.client.EmojiPicker.click(mx, my, this.width, this.height, this.textRenderer);
        if (picked != null) {
            if (!picked.isEmpty() && chatField != null) chatField.write(picked);
            cir.setReturnValue(true);
            return;
        }
        // le drag n'est armé que si le joueur a activé le mode souris (⚙)
        if (!gg.echelon.harbor.client.ChatLayout.mouseResize) return;
        float[] p = harbor$panel();
        int mode = harbor$zone(mx, my, p);
        if (mode == 0) return;
        harbor$drag = mode;
        harbor$dragX = mx;
        harbor$dragY = my;
        harbor$startOffX = gg.echelon.harbor.client.ChatLayout.offX;
        harbor$startOffY = gg.echelon.harbor.client.ChatLayout.offY;
        harbor$startW = p[2];
        harbor$startH = p[3];
        cir.setReturnValue(true);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (harbor$drag == 0) return super.mouseDragged(mx, my, button, dx, dy);
        double tx = mx - harbor$dragX, ty = my - harbor$dragY;
        if (harbor$drag == 1) {
            // déplacement libre, clampé à l'écran par ChatHudMixin au rendu
            gg.echelon.harbor.client.ChatLayout.offX = (float) (harbor$startOffX + tx);
            gg.echelon.harbor.client.ChatLayout.offY = (float) (harbor$startOffY + ty);
        } else {
            // le bas reste ancré : largeur = bord droit vers la droite,
            // hauteur = bord haut vers le haut (donc -ty agrandit).
            if (harbor$drag == 2 || harbor$drag == 4) harbor$applyWidth((float) (harbor$startW + tx));
            if (harbor$drag == 3 || harbor$drag == 4) harbor$applyHeight((float) (harbor$startH - ty));
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (harbor$drag != 0) {
            harbor$drag = 0;
            this.client.options.write();
            gg.echelon.harbor.client.ChatLayout.save();
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    /** poignées lisibles : bord droit = largeur, bord haut = hauteur, coin =
     *  les deux, pilule centrale = déplacer. Surbrillance verte au survol/drag. */
    @Inject(method = "render", at = @At("TAIL"))
    private void harbor$handles(net.minecraft.client.gui.DrawContext ctx,
                                int mouseX, int mouseY, float delta, CallbackInfo ci) {
        if (!gg.echelon.harbor.client.ChatLayout.mouseResize) return;
        float[] p = harbor$panel();
        float top = p[1] - p[3], right = p[0] + p[2];
        int hz = harbor$drag != 0 ? harbor$drag : harbor$zone(mouseX, mouseY, p);
        int idle = 0x55FFFFFF, hot = 0xFF5AE68C;

        // bord droit (largeur) — barre verticale
        boolean hw = hz == 2 || hz == 4;
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, right - 1.5f, top + 3, 3, p[3] - 6,
                1.5f, hw ? hot : idle);
        // bord haut (hauteur) — barre horizontale
        boolean hh = hz == 3 || hz == 4;
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, p[0] + 3, top - 1.5f, p[2] - 6, 3,
                1.5f, hh ? hot : idle);
        // coin haut-droit (les deux) — petit carré arrondi
        boolean hc = hz == 4;
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, right - 4, top - 4, 8, 8, 3,
                hc ? hot : idle);
        if (hc) {
            gg.echelon.harbor.client.HarborShaders.outline(ctx, right - 6, top - 6, 12, 12, 4,
                    1.1f, 0x805AE68C);
        }
        // pilule de déplacement centrée sur le bord haut (par-dessus la barre)
        boolean hg = hz == 1;
        float gw = Math.min(40f, p[2] * 0.4f);
        gg.echelon.harbor.client.HarborShaders.rrect(ctx, p[0] + p[2] / 2 - gw / 2, top - 2f,
                gw, 4, 2f, hg ? hot : 0x99FFFFFF);
    }
}
