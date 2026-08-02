package gg.echelon.harbor.client.mixin;

import gg.echelon.harbor.client.ChatLayout;
import gg.echelon.harbor.client.HarborShaders;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.client.gui.hud.ChatHudLine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * CHAT MODERNE : quand le chat est ouvert, un SEUL panneau nuit grainy arrondi
 * remplace les bandes noires par ligne (qui sont annulées). Chat fermé :
 * rendu vanilla intact (messages récents avec leur fondu).
 * Tout le rendu est décalé par l'offset libre du joueur (ChatLayout), et les
 * clics (liens, survol) sont corrigés du même offset.
 */
@Mixin(ChatHud.class)
public abstract class ChatHudMixin {

    @Shadow @Final private MinecraftClient client;
    @Shadow @Final private List<ChatHudLine.Visible> visibleMessages;

    @Shadow public abstract boolean isChatFocused();
    @Shadow public abstract int getVisibleLineCount();
    @Shadow public abstract int getWidth();
    @Shadow public abstract double getChatScale();
    @Shadow public abstract int getLineHeight();

    /** décale TOUT le chat (fermé comme ouvert) à la position choisie. */
    @Inject(method = "render", at = @At("HEAD"))
    private void harbor$offsetPush(DrawContext ctx, int currentTick, int mouseX, int mouseY,
                                   boolean focused, CallbackInfo ci) {
        ChatLayout.load();
        float scale = (float) getChatScale();
        float w = getWidth() * scale + 8;
        float h = getVisibleLineCount() * getLineHeight() * scale + 8;
        ChatLayout.clamp(client.getWindow().getScaledWidth(),
                client.getWindow().getScaledHeight(), w, h);
        ctx.getMatrices().push();
        // ARRIVÉE EN DOUCEUR : à chaque nouveau message, la pile entière part
        // d'une hauteur de ligne plus bas et remonte en ~170 ms. Un message
        // n'apparaît plus « d'un coup » au milieu des autres, il pousse la
        // pile — c'est le geste qu'on lit sans y penser. Le décalage est
        // purement visuel : la géométrie de clic reste celle de vanilla.
        ctx.getMatrices().translate(ChatLayout.offX,
                ChatLayout.offY + gg.echelon.harbor.client.ClientChat.slideOffset(getLineHeight() * scale), 0);

        float bottom = client.getWindow().getScaledHeight() - 40;

        // panneau de fond (chat ouvert seulement)
        if (isChatFocused() && !visibleMessages.isEmpty()) {
            int lines = Math.min(getVisibleLineCount(), visibleMessages.size());
            float bh = lines * getLineHeight() * scale + 8;
            // fond du panneau : navy DA, ou la teinte choisie dans l'éditeur de HUD
            int bg = gg.echelon.harbor.client.HudOptions.tint_chat == -1
                    ? 0x0B141C : gg.echelon.harbor.client.HudOptions.tint_chat;
            HarborShaders.rrect(ctx, 2, bottom - bh, w, bh, 8, 0xC8000000 | bg, 0, 0, 0.07f);
            HarborShaders.outline(ctx, 2, bottom - bh, w, bh, 8, 1.1f, 0x24FFFFFF);
        }

        harbor$mentionOverlay(ctx, w, scale, bottom);
        harbor$tagPills(ctx, scale, bottom, currentTick);
        harbor$stackBadges(ctx, scale, bottom, currentTick);
    }

    /**
     * PILULES DE TAGS : le badge de rang (préfixe de grade + rang) et le tag de
     * clan sont dessinés dans une pilule SDF arrondie teintée derrière le texte.
     * Les segments sont repérés par leur fonte marqueur (voir ClientChat.pills) ;
     * on ne dessine QUE sur la première ligne visuelle d'un message (celle qui
     * porte le tag — une ligne wrappée n'a pas de segment marqué). La pilule ne
     * consomme aucune largeur : elle est peinte AVANT le texte vanilla (fond),
     * la mise en page et les hitbox de clic restent donc exactes.
     */
    @org.spongepowered.asm.mixin.Unique
    private void harbor$tagPills(DrawContext ctx, float scale, float bottom, int currentTick) {
        if (visibleMessages.isEmpty()) return;
        var tr = client.textRenderer;
        int lineHeight = getLineHeight();
        int maxLines = Math.min(getVisibleLineCount(), visibleMessages.size());
        boolean focused = isChatFocused();

        ctx.getMatrices().push();
        ctx.getMatrices().translate(0f, bottom, 0f);
        ctx.getMatrices().scale(scale, scale, 1f);

        for (int i = 0; i < maxLines; i++) {
            ChatHudLine.Visible line = visibleMessages.get(i);
            // chat fermé : ne pas peindre par-dessus un message déjà estompé
            if (!focused && currentTick - line.addedTime() >= 200) continue;
            var p = gg.echelon.harbor.client.ClientChat.pills(tr, line.content());
            // PLUS DE PASTILLE AUTOUR DU RANG : un encadré coloré par ligne,
            // répété à chaque message, transformait le chat en tableau de
            // badges. La couleur du rang porte déjà l'information — l'entourer
            // ne l'ajoute pas, elle la crie. Seul le tag de clan garde sa
            // pastille : il est court, ponctuel, et sert de repère d'équipe.
            if (!p.clan) continue;
            float pillH = 10f;
            float py = -(i + 1) * lineHeight + (lineHeight - pillH) * 0.5f;
            harbor$drawPill(ctx, 4f + p.cx0, py, p.cx1 - p.cx0, pillH, p.cColor);
        }
        ctx.getMatrices().pop();
    }

    @org.spongepowered.asm.mixin.Unique
    private void harbor$drawPill(DrawContext ctx, float x, float y, float w, float h, int rgb) {
        if (w <= 0.5f) return;
        float pad = 2.5f;
        int c = rgb & 0xFFFFFF;
        HarborShaders.rrect(ctx, x - pad, y, w + pad * 2, h, h * 0.5f, 0x3D000000 | c);
        HarborShaders.outline(ctx, x - pad, y, w + pad * 2, h, h * 0.5f, 1.0f, 0xC0000000 | c);
    }

    /**
     * BADGES ×N : une ligne répétée n'est pas empilée, elle remonte en bas du
     * chat avec un compteur. Le badge est peint À DROITE du texte, en overlay :
     * il ne consomme aucune largeur, donc la mise en page vanilla et les
     * conversions toChatLineX/Y restent exactes. Un pulse bref accompagne
     * l'incrément pour que l'œil accroche la répétition.
     */
    @org.spongepowered.asm.mixin.Unique
    private void harbor$stackBadges(DrawContext ctx, float scale, float bottom, int currentTick) {
        if (!gg.echelon.harbor.client.ChatStack.enabled || visibleMessages.isEmpty()) return;
        var tr = client.textRenderer;
        int lineHeight = getLineHeight();
        int maxLines = Math.min(getVisibleLineCount(), visibleMessages.size());
        boolean focused = isChatFocused();

        long dt = System.currentTimeMillis() - gg.echelon.harbor.client.ChatStack.flashAt;
        boolean flashing = dt >= 0 && dt < gg.echelon.harbor.client.ChatStack.FLASH_MS;
        float pulse = flashing
                ? 1f - (dt / (float) gg.echelon.harbor.client.ChatStack.FLASH_MS) : 0f;

        // repère du chat : origine en bas à gauche, à l'échelle des messages
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0f, bottom, 0f);
        ctx.getMatrices().scale(scale, scale, 1f);

        int entry = 0;
        for (int i = 0; i < maxLines; i++) {
            ChatHudLine.Visible line = visibleMessages.get(i);
            if (!line.endOfEntry()) continue;   // on ne marque que la DERNIÈRE ligne visuelle
            int count = entry < gg.echelon.harbor.client.ClientChat.TOP_COUNTS.length
                    ? gg.echelon.harbor.client.ClientChat.TOP_COUNTS[entry] : 1;
            entry++;
            if (count < 2) continue;
            // chat fermé : ne pas marquer un message que le vanilla a déjà estompé
            if (!focused && currentTick - line.addedTime() >= 200) break;

            int bw = gg.echelon.harbor.client.ChatStack.width(tr, count);
            float bx = 4f + tr.getWidth(line.content()) + 4f;
            float by = -(i + 1) * lineHeight + (lineHeight - 10) * 0.5f;
            float bwF = bw + 8f, bhF = 10f;

            int glow = (int) (pulse * (entry == 1 ? 1f : 0f) * 0x60);
            gg.echelon.harbor.client.HarborShaders.rrect(ctx, bx, by, bwF, bhF, 5f,
                    0xE6000000 | gg.echelon.harbor.client.ChatStack.NAVY);
            gg.echelon.harbor.client.HarborShaders.outline(ctx, bx, by, bwF, bhF, 5f, 1.0f,
                    ((0x55 + glow) << 24) | gg.echelon.harbor.client.ChatStack.GREEN);
            ctx.drawText(tr, gg.echelon.harbor.client.ChatStack.label(count),
                    (int) (bx + 4), (int) (by + 1), 0xFF000000
                            | gg.echelon.harbor.client.ChatStack.GREEN, false);
        }
        ctx.getMatrices().pop();
    }

    /**
     * MENTION : quand quelqu'un écrit @TonPseudo, son message s'allume en jaune
     * derrière le texte puis s'estompe. Dessiné AVANT les lignes vanilla (on est
     * au HEAD du render) pour rester un fond, jamais un voile sur le texte.
     */
    @org.spongepowered.asm.mixin.Unique
    private void harbor$mentionOverlay(DrawContext ctx, float w, float scale, float bottom) {
        long dt = System.currentTimeMillis() - gg.echelon.harbor.client.ClientChat.mentionAt;
        if (dt < 0 || dt > gg.echelon.harbor.client.ClientChat.MENTION_MS) return;
        if (visibleMessages.isEmpty()) return;

        // nb de lignes visuelles du message le plus récent (celui qui te mentionne) :
        // les entrées sont stockées de la plus récente à la plus ancienne, et la
        // DERNIÈRE ligne d'un message porte endOfEntry = true.
        int n = gg.echelon.harbor.client.ClientChat.mentionLines;
        if (n < 0) {
            n = 1;
            while (n < visibleMessages.size() && !visibleMessages.get(n).endOfEntry()) n++;
            gg.echelon.harbor.client.ClientChat.mentionLines = n;
        }
        n = Math.min(n, Math.max(1, getVisibleLineCount()));

        float k = dt / (float) gg.echelon.harbor.client.ClientChat.MENTION_MS;
        float fade = (1f - k) * (1f - k);           // extinction douce
        float pulse = 0.75f + 0.25f * (float) Math.sin(dt * 0.007);
        int alpha = (int) (0x66 * fade * pulse) & 0xFF;
        if (alpha < 3) return;

        float lh = getLineHeight() * scale;
        float h = n * lh + 2;
        float top = bottom - h + 1;
        HarborShaders.rrect(ctx, 2, top, w, h, 4, (alpha << 24) | 0xFFE24A);
        HarborShaders.outline(ctx, 2, top, w, h, 4, 1.0f,
                ((int) (0xB0 * fade) << 24) | 0xFFE24A);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void harbor$offsetPop(DrawContext ctx, int currentTick, int mouseX, int mouseY,
                                  boolean focused, CallbackInfo ci) {
        ctx.getMatrices().pop();
    }

    /** CANAUX : chaque message est stocké taggé par canal ; ceux d'un autre
     *  canal ne s'affichent pas (ClientChat rebâtit l'affichage au switch). */
    @Inject(method = "addMessage(Lnet/minecraft/text/Text;Lnet/minecraft/network/message/MessageSignatureData;Lnet/minecraft/client/gui/hud/MessageIndicator;)V",
            at = @At("HEAD"), cancellable = true)
    private void harbor$channelFilter(net.minecraft.text.Text message,
                                      net.minecraft.network.message.MessageSignatureData signature,
                                      net.minecraft.client.gui.hud.MessageIndicator indicator,
                                      CallbackInfo ci) {
        if (!gg.echelon.harbor.client.ClientChat.onMessage(message)) ci.cancel();
    }

    /** FIL DE CONNEXIONS : les join/leave système partent en bas-droite
     *  (JoinFeedHud) au lieu du chat — sauf si le fil est désactivé dans les
     *  réglages (comportement vanilla restauré). Détection par clé de
     *  traduction, jamais par regex sur la chaîne affichée. */
    @Inject(method = "addMessage(Lnet/minecraft/text/Text;Lnet/minecraft/network/message/MessageSignatureData;Lnet/minecraft/client/gui/hud/MessageIndicator;)V",
            at = @At("HEAD"), cancellable = true)
    private void harbor$joinFeed(net.minecraft.text.Text message,
                                 net.minecraft.network.message.MessageSignatureData signature,
                                 net.minecraft.client.gui.hud.MessageIndicator indicator,
                                 CallbackInfo ci) {
        if (gg.echelon.harbor.client.JoinFeedHud.intercept(message)) ci.cancel();
    }

    /** clics/survol : la souris doit être ramenée dans le repère du chat décalé. */
    @ModifyVariable(method = "toChatLineX", at = @At("HEAD"), argsOnly = true)
    private double harbor$fixMouseX(double x) {
        return x - ChatLayout.offX;
    }

    @ModifyVariable(method = "toChatLineY", at = @At("HEAD"), argsOnly = true)
    private double harbor$fixMouseY(double y) {
        return y - ChatLayout.offY;
    }

    /** chat ouvert : plus de bandes noires par ligne (le panneau fait le fond). */
    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/DrawContext;fill(IIIII)V"))
    private void harbor$lineFills(DrawContext ctx, int x1, int y1, int x2, int y2, int color) {
        if (!isChatFocused()) ctx.fill(x1, y1, x2, y2, color);
    }
}
