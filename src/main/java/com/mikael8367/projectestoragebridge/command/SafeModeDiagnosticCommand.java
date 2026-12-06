package com.mikael8367.projectestoragebridge.command;

import com.mikael8367.projectestoragebridge.integration.LegacyKnowledgeLedgerDiagnostic;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.TextComponentString;

/** Player-only, OP-gated, read-only diagnostics. */
public final class SafeModeDiagnosticCommand extends CommandBase {

    @Override
    public String getName() {
        return "psb";
    }

    @Override
    public String getUsage(ICommandSender sender) {
        return "/psb <status|ledger>";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 2;
    }

    @Override
    public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        if (!(sender instanceof EntityPlayerMP)) {
            sender.sendMessage(new TextComponentString("[PSB] Este diagnóstico está disponível somente para jogadores online."));
            return;
        }
        if (args.length > 1) {
            throw new WrongUsageException(getUsage(sender));
        }

        String action = args.length == 0 ? "status" : args[0];
        if ("status".equalsIgnoreCase(action)) {
            sendStatus((EntityPlayerMP) sender);
        } else if ("ledger".equalsIgnoreCase(action)) {
            sendLedger((EntityPlayerMP) sender);
        } else {
            throw new WrongUsageException(getUsage(sender));
        }
    }

    private static void sendStatus(EntityPlayerMP player) {
        player.sendMessage(new TextComponentString("[PSB] Relatório de diagnóstico: somente leitura."));
        player.sendMessage(new TextComponentString(
            "[PSB] Nesta versão, os ganchos de conversão, retirada virtual e eventos de conhecimento não são registrados. As conversões da ponte estão pausadas."));
        player.sendMessage(new TextComponentString(
            "[PSB] Consultas limitadas ao jogador que executou o comando; não aceita alvo de outro jogador."));
        player.sendMessage(new TextComponentString(
            "[PSB] O relatório não verifica nem altera o estado global dos ganchos de transação do mod."));
    }

    private static void sendLedger(EntityPlayerMP player) {
        LegacyKnowledgeLedgerDiagnostic.Snapshot snapshot =
            LegacyKnowledgeLedgerDiagnostic.inspect(player.getEntityData());
        player.sendMessage(new TextComponentString("[PSB] Ledger legado temporário do PSB (somente leitura):"));
        player.sendMessage(new TextComponentString(
            "[PSB] Registros temporary_network_knowledge: " + snapshot.getRecordCount()
                + "; registros com campos NBT malformados: " + snapshot.getMalformedRecordCount() + "."));
        player.sendMessage(new TextComponentString(
            "[PSB] Estrutura NBT: " + (snapshot.hasMalformedStructure() ? "malformada; contagem pode ser parcial." : "tipos conferidos; validade dos itens não verificada.")));
    }
}
