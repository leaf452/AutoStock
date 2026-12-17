package com.yg.autostock;

import java.util.*;
import java.util.function.ToIntFunction;

/** Immutable quantities are captured once per order, independent of warehouse runs. */
final class Rules {
    enum Unit {
        ITEM("个"), STACK("组"), BOX("盒");
        final String text;
        Unit(String text) { this.text = text; }
        long units(int stack) { return this == BOX ? 27L * stack : this == STACK ? stack : 1L; }
        Unit next() { return values()[(ordinal()+1)%3]; }
    }
    record Tier(int limit, Unit in, int plus, Unit out) {
        Tier {
            if (limit < 0 || plus < 0 || in == null || out == null)
                throw new IllegalArgumentException("档位必须是非负整数");
        }
        long floor(int s) { return limit * in.units(s); }
        long extra(int s) { return plus * out.units(s); }
        String describe() { return "超过 " + limit + in.text + "  多拿 " + plus + out.text; }
    }
    // Missing order/blocked fields are the 1.5 single-choice format.
    record Preference(String item, List<String> order, Set<String> blocked) {
        Preference(String item) {this(item,List.of(),Set.of());}
        Preference {
            order=order==null?List.of():List.copyOf(new LinkedHashSet<>(order));
            blocked=blocked==null?Set.of():Collections.unmodifiableSet(new LinkedHashSet<>(blocked));
            if (!order.isEmpty()) {
                item="";
                for (String option:order) if (!blocked.contains(option)) {item=option;break;}
            }
        }
        boolean ranked() {return !order.isEmpty();}
        List<String> enabled() {
            if (!ranked()) return List.of(item);
            return order.stream().filter(s->!blocked.contains(s)).toList();
        }
        Preference expanded(List<String> options) {
            var sorted=new LinkedHashSet<String>();
            if (!ranked() && options.contains(item)) sorted.add(item);
            for (var id:order) if (options.contains(id)) sorted.add(id);
            var excluded=new LinkedHashSet<>(blocked);
            // Never opt into new data-pack alternatives behind a saved allow-list.
            for (String option:options) if (sorted.add(option) && ranked()) excluded.add(option);
            excluded.retainAll(sorted);
            return new Preference(item,List.copyOf(sorted),excluded);
        }
    }
    record Request(String item, int count) {}
    record Line(int original, int extra, int target, String tier) {}
    record Ticket(Map<String, Line> lines, Map<String, Integer> ignored, Set<String> unrenamed) {
        Ticket(Map<String,Line> lines,Map<String,Integer> ignored) {this(lines,ignored,Set.of());}
        long count() { return lines.values().stream().mapToLong(Line::target).sum(); }
    }
    static List<Tier> defaults() {
        return new ArrayList<>(List.of(new Tier(1, Unit.BOX, 1, Unit.STACK),
                new Tier(1, Unit.STACK, 10, Unit.ITEM)));
    }
    static Set<String> defaultIgnore() {
        var list = new LinkedHashSet<String>();
        list.add("minecraft:shulker_box");
        for (var dye : "white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown green red black".split(" "))
            list.add("minecraft:" + dye + "_shulker_box");
        return list;
    }
    static void validate(List<Tier> tiers, int stack) {
        if (stack == 1) return;
        Map<Long, Long> matches = new HashMap<>();
        for (Tier t : tiers) {
            long e = t.extra(stack);
            Long prev = matches.put(t.floor(stack), e);
            if (prev != null && prev != e)
                throw new IllegalArgumentException("每组 " + stack + " 时，" + t.floor(stack) + " 个的档位冲突");
        }
    }
    static Line calculate(int qty, int stack, List<Tier> tiers) {
        if (stack < 1 || qty < 0) throw new IllegalArgumentException("数量或堆叠数无效");
        if (stack == 1) return new Line(qty, 0, qty, "不可堆叠");
        validate(tiers, stack);
        var t = tiers.stream().filter(v -> qty > v.floor(stack))
                .max(Comparator.comparingLong(v -> v.floor(stack))).orElse(null);
        long extra = t == null ? 0 : t.extra(stack);
        if (qty + extra > Integer.MAX_VALUE) throw new IllegalArgumentException("目标数量过大，请拆单");
        return new Line(qty, (int)extra, qty + (int)extra, t == null ? "其余数量" : t.describe());
    }
    static Ticket prepare(Collection<Request> requests, ToIntFunction<String> maxStack,
                          Set<String> ignore, List<Tier> tiers) {
        Map<String, Integer> merged = new LinkedHashMap<>(), ignored = new LinkedHashMap<>();
        for (var r : requests) {
            if (r.count < 0 || r.item == null || r.item.isBlank()) throw new IllegalArgumentException("清单条目无效");
            if (r.count > 0) add(merged, r.item, r.count);
        }
        Map<String, Line> targets = new LinkedHashMap<>();
        merged.forEach((id, n) -> {
            if (ignore.contains(ContainerList.base(id))) ignored.put(id,n);
            else targets.put(id, calculate(n, maxStack.applyAsInt(id), tiers));
        });
        return new Ticket(Collections.unmodifiableMap(targets), Collections.unmodifiableMap(ignored));
    }
    static void add(Map<String,Integer> map, String id, int amount) {
        if (amount == 0) return;
        long next = (long)map.getOrDefault(id, 0) + amount;
        if (next < 0 || next > Integer.MAX_VALUE) throw new IllegalArgumentException("数量越界 · " + id);
        if (next == 0) map.remove(id); else map.put(id, (int)next);
    }
    static Map<String,Integer> sum(Map<String,Integer> a, Map<String,Integer> b) {
        Map<String,Integer> out = new LinkedHashMap<>(a);
        b.forEach((id,n) -> add(out, id, n));
        return out;
    }
}
