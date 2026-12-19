import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import net.fabricmc.mappingio.*;
import net.fabricmc.mappingio.adapter.*;
import net.fabricmc.mappingio.format.MappingFormat;
import net.fabricmc.mappingio.tree.MemoryMappingTree;

/** Join Fabric intermediary and Mojang client symbols for the last obfuscated release. */
class Names {
    public static void main(String[] args) throws Exception {
        var tree=new MemoryMappingTree();
        try(var jar=new JarFile(args[0]); var in=new InputStreamReader(jar.getInputStream(jar.getEntry("mappings/mappings.tiny")))) {
            MappingReader.read(in,tree);
        }
        var map=Path.of("client.txt");
        var ns=MappingReader.getNamespaces(map,MappingFormat.PROGUARD_FILE);
        var join=new MappingSourceNsSwitch(tree,"official");
        MappingReader.read(map,MappingFormat.PROGUARD_FILE,new MappingNsRenamer(join,Map.of(ns.get(0),"named",ns.get(1),"official")));
        try(var writer=MappingWriter.create(Path.of("symbols.tiny"),MappingFormat.TINY_2_FILE)){
            tree.accept(writer);
        }
        int named=tree.getNamespaceId("named"),inter=tree.getNamespaceId("intermediary");
        var hooks=Set.of("startUseItem","startAttack","continueAttack","startDestroyBlock","continueDestroyBlock",
                "useItemOn","useItem","handleContainerContent","handleContainerSetSlot","handleTakeItemEntity");
        try(var out=Files.newBufferedWriter(Path.of("hooks.txt"))){
            for(var cls:tree.getClasses()) {
                String owner=cls.getName(named);
                if (!Set.of("net/minecraft/client/Minecraft","net/minecraft/client/multiplayer/MultiPlayerGameMode",
                        "net/minecraft/network/protocol/game/ClientGamePacketListener").contains(Objects.toString(owner,""))) continue;
                for(var m:cls.getMethods()) {
                    if(hooks.contains(Objects.toString(m.getName(named),""))) out.write(m.getName(named)+" "+m.getName(inter)+"\n");
                }
            }
        }
    }
}
