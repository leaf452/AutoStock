package com.yg.autostock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.VersionParsingException;
import net.minecraft.client.Minecraft;

final class Updates {
    static final URI REPOSITORY=URI.create("https://github.com/leaf452/AutoStock");
    private static final URI API=URI.create("https://api.github.com/repos/leaf452/AutoStock/releases?per_page=30");
    private static final Pattern STABLE=Pattern.compile("[vV]?([0-9]+(?:\\.[0-9]+){1,2})");
    enum Status { IDLE, CHECKING, CURRENT, AVAILABLE, FAILED }
    record Release(String version,String notes,URI page,String asset) {}
    record Result(Status status,String message,Release release) {}

    // Runtime state is read and updated only on the client thread.
    private static Result result=new Result(Status.IDLE,"尚未检查",null);
    private static boolean startupChecked;
    private static Release pendingNotice;

    private Updates() {}

    static String installedVersion() {return modVersion("autostock");}

    private static String modVersion(String id) {
        return FabricLoader.getInstance().getModContainer(id).orElseThrow()
                .getMetadata().getVersion().getFriendlyString();
    }

    static Result result() {return result;}

    static void checkAtStartup(Minecraft mc) {
        if (startupChecked) return;
        startupChecked=true;
        check(mc,true);
    }

    static void check(Minecraft mc,boolean startup) {
        if (result.status==Status.CHECKING) return;
        String installed=installedVersion();
        String game=modVersion("minecraft");
        result=new Result(Status.CHECKING,"正在检查更新…",null);
        CompletableFuture.supplyAsync(()->fetch(installed,game)).whenComplete((checked,error)->mc.execute(()->{
            if (error!=null) {
                AutoStock.LOG.warn("AutoStock 更新检查失败",error);
                result=new Result(Status.FAILED,"检查失败，请稍后重试",null);
                return;
            }
            result=checked;
            if (startup && checked.release!=null) pendingNotice=checked.release;
        }));
    }

    static void notifyInGame() {
        if (pendingNotice==null) return;
        if (AutoStock.db!=null && AutoStock.db.cfg.autoUpdateCheck)
            AutoStock.say("发现 AutoStock "+pendingNotice.version+" · 在设置的「版本与更新」查看");
        pendingNotice=null;
    }

    private static Result fetch(String installed,String game) {
        // One request on a worker thread. Avoid the Windows NIO loopback selector used by HttpClient.
        HttpURLConnection connection=null;
        try {
            connection=(HttpURLConnection)API.toURL().openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept","application/vnd.github+json");
            connection.setRequestProperty("User-Agent","AutoStock/"+installed);
            int status=connection.getResponseCode();
            if (status==429 || (status==403 && (connection.getHeaderField("retry-after")!=null ||
                    "0".equals(connection.getHeaderField("x-ratelimit-remaining")))))
                return new Result(Status.FAILED,"GitHub 请求达到限额，请稍后重试",null);
            if (status!=200) return new Result(Status.FAILED,"GitHub 暂时无法访问（HTTP "+status+"）",null);
            try (var input=connection.getInputStream()) {
                return compare(new String(input.readNBytes(4*1024*1024),StandardCharsets.UTF_8),installed,game);
            }
        } catch (IOException ex) {
            return new Result(Status.FAILED,"无法连接 GitHub 或连接超时，请重试",null);
        } catch (IllegalArgumentException ex) {
            return new Result(Status.FAILED,"无法读取 GitHub 的发布信息",null);
        } finally {
            if (connection!=null) connection.disconnect();
        }
    }

    static Result compare(String json,String installed,String minecraft) {
        SemanticVersion current=version(installed);
        if (current==null) throw new IllegalArgumentException("无法识别已安装版本");
        final JsonArray releases;
        try {
            var parsed=JsonParser.parseString(json);
            if (!parsed.isJsonArray()) throw new IllegalArgumentException("发布列表格式无效");
            releases=parsed.getAsJsonArray();
        } catch (JsonParseException ex) {
            throw new IllegalArgumentException("发布列表格式无效",ex);
        }
        Release best=null;
        SemanticVersion bestVersion=null;
        for (var entry:releases) {
            if (!entry.isJsonObject()) continue;
            var release=entry.getAsJsonObject();
            if (flag(release,"draft") || flag(release,"prerelease")) continue;
            String tag=string(release,"tag_name");
            var stable=STABLE.matcher(tag);
            if (!stable.matches()) continue;
            String name=stable.group(1);
            SemanticVersion candidate=version(name);
            if (candidate==null || bestVersion!=null && candidate.compareTo(bestVersion)<=0) continue;
            String asset=asset(release,candidate,minecraft);
            if (asset==null) continue;
            var page=URI.create(REPOSITORY+"/releases/tag/"+tag);
            best=new Release(name,string(release,"body"),page,asset);
            bestVersion=candidate;
        }
        if (best==null) return new Result(Status.CURRENT,"未找到适用于 Minecraft "+minecraft+" 的正式发布",null);
        int difference=bestVersion.compareTo(current);
        if (difference>0) return new Result(Status.AVAILABLE,"发现兼容版本 "+best.version,best);
        return new Result(Status.CURRENT,"GitHub 最新兼容版本 "+best.version+
                (difference==0?" · 已是最新版":" · 当前安装的版本更高"),null);
    }

    static Optional<Release> select(String json,String installed,String minecraft) {
        return Optional.ofNullable(compare(json,installed,minecraft).release());
    }

    private static String asset(JsonObject release,SemanticVersion expected,String minecraft) {
        if (!(release.get("assets") instanceof JsonArray assets)) return null;
        for (var item:assets) {
            if (!item.isJsonObject()) continue;
            String name=string(item.getAsJsonObject(),"name");
            String lower=name.toLowerCase(Locale.ROOT);
            if (!lower.startsWith("autostock-") || !lower.endsWith(".jar")) continue;
            int marker=lower.lastIndexOf("-mc");
            if (marker<10) continue;
            String target=lower.substring(marker+3,lower.length()-4);
            SemanticVersion declared=version(lower.substring(10,marker));
            if (declared!=null && declared.compareTo(expected)==0 && compatible(target,minecraft)) return name;
        }
        return null;
    }

    private static boolean compatible(String target,String minecraft) {
        if (target.equals(minecraft)) return true;
        if (target.equals("26.1"))
            return minecraft.equals("26.1.0") || minecraft.equals("26.1.1") || minecraft.equals("26.1.2");
        return target.equals("26.3") && minecraft.matches("26\\.3\\.[0-9]+");
    }

    private static SemanticVersion version(String value) {
        if (value.startsWith("v") || value.startsWith("V")) value=value.substring(1);
        try {return SemanticVersion.parse(value);}
        catch (VersionParsingException ex) {return null;}
    }

    private static boolean flag(JsonObject object,String key) {
        JsonElement value=object.get(key);
        return value!=null && value.isJsonPrimitive() && value.getAsBoolean();
    }

    private static String string(JsonObject object,String key) {
        JsonElement value=object.get(key);
        return value!=null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()?value.getAsString():"";
    }
}
