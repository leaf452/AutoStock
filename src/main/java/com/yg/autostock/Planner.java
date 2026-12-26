package com.yg.autostock;

import java.util.*;
import static com.yg.autostock.Rules.*;

/**
 * An independent plan for a bounded batch. Only complete recipe applications are committed.
 * Surplus is credited to the bag, even midway through a tree. The live client subsequently
 * rebuilds the plan from the contents it actually obtained if a shelf or recipe changes.
 */
final class Planner {
    enum Tool { TABLE, CUTTER }
    record Source(int count, boolean bulk, String blocked) {
        int usable() { return blocked.isEmpty() ? (bulk ? Integer.MAX_VALUE : count) : 0; }
    }
    // Table slots are row-major in a 3x3 grid. The cutter uses a single input.
    record Recipe(String name, String result, int yield, Tool tool, List<List<String>> slots) {
        // A compound choice is the complete input multiset. Repeated items carry the ratio.
        String route() {
            if (slots.stream().anyMatch(g->g.size()>1)) return "";
            return String.join("+",slots.stream().flatMap(List::stream).sorted().toList());
        }
        boolean allows(String id) {
            return id.indexOf('+')>=0 ? id.equals(route()) : slots.stream().anyMatch(g -> g.contains(id));
        }
    }
    record Make(Recipe recipe, List<String> inputs, int times) {
        Map<String,Integer> totals() {
            var map = new LinkedHashMap<String,Integer>();
            for (String id : inputs) if (!id.isEmpty()) add(map, id, times);
            return map;
        }
    }
    record Batch(int produced, Map<String,Integer> take, List<Make> make,
                 Map<String,Integer> surplus, String issue) {}
    private record Candidate(Recipe recipe,int rank,List<List<String>> inputs) {}
    private final Map<String,List<Recipe>> recipes;
    private final Set<Tool> stations;
    private final Map<String, Source> sources;
    private final Map<String, Preference> preferences;
    private final Set<String> disabled;
    private final Set<String> noCraft;
    private String excludedSource;
    private int budget;
    private String issue;
    private int causeDepth;
    // Only failed supply paths need a second look. A successful alternative
    // discards the shortfalls of the choices it replaced.
    private final List<String> shortfalls=new ArrayList<>();
    Set<String> shortfalls() {return new LinkedHashSet<>(shortfalls);}
    private void restore(int mark) {
        if (mark<shortfalls.size()) shortfalls.subList(mark,shortfalls.size()).clear();
    }
    private static final class State {
        Map<String,Integer> bag, take;
        List<Make> make;
        State(Map<String,Integer> loose) {
            bag = new LinkedHashMap<>(loose);
            take = new LinkedHashMap<>();
            make = new ArrayList<>();
        }
        State copy() {
            State c = new State(bag);
            c.take.putAll(take);
            c.make.addAll(make);
            return c;
        }
        void adopt(State c) { bag=c.bag; take=c.take; make=c.make; }
        void craft(Recipe r, List<String> slots) {
            // Move an identical operation forward only across independent producers.
            // All warehouse withdrawals are already present when crafting begins.
            for (int i=make.size()-1;i>=0;i--) {
                Make prev=make.get(i);
                if (slots.contains(prev.recipe.result)) break;
                if (prev.recipe.equals(r) && prev.inputs.equals(slots)) {
                    make.set(i, new Make(r, slots, prev.times+1));
                    return;
                }
            }
            make.add(new Make(r, slots, 1));
        }
    }
    Planner(Map<String,List<Recipe>> recipes, Set<Tool> stations, Map<String,Source> sources,
            Map<String,Preference> preferences, Set<String> disabled) {
        this(recipes,stations,sources,preferences,disabled,Set.of());
    }
    Planner(Map<String,List<Recipe>> recipes, Set<Tool> stations, Map<String,Source> sources,
            Map<String,Preference> preferences, Set<String> disabled, Set<String> noCraft) {
        this.recipes=recipes; this.stations=stations; this.sources=sources;
        this.preferences=preferences; this.disabled=disabled; this.noCraft=noCraft;
    }
    Batch plan(String id, int need, Map<String,Integer> loose) {
        return plan(id,need,loose,false);
    }
    Batch plan(String id, int need, Map<String,Integer> loose,boolean craftTarget) {
        excludedSource=craftTarget?id:null;
        shortfalls.clear();
        issue=""; causeDepth=-1; budget=25000;
        State s = new State(loose);
        int n = pull(s, id, need, new LinkedHashSet<>(),Set.of());
        return new Batch(n, s.take, s.make, s.bag, n == need ? "" : issue);
    }
    private Source source(String id) {
        return id.equals(excludedSource)?null:sources.get(id);
    }
    // Each scheduled station batch reserves finite stock before planning its successor.
    Planner after(Map<String,Integer> taken) {
        var left=new LinkedHashMap<>(sources);
        taken.forEach((id,n)->left.computeIfPresent(id,(key,s)->s.bulk?s:
                new Source(Math.max(0,s.count-n),false,s.blocked)));
        return new Planner(recipes,stations,left,preferences,disabled,noCraft);
    }
    int usable(String id) {
        var stock=sources.get(id);
        return stock==null?0:stock.usable();
    }
    private int remaining(String id, State s) {
        Source src = source(id);
        return src == null ? 0 : Math.max(0, src.usable()-s.take.getOrDefault(id,0));
    }
    private void fail(int depth, String why) {
        if (depth > causeDepth) { issue=why; causeDepth=depth; }
    }
    private int pull(State s, String id, int need, Set<String> chain,Set<String> protectedItems) {
        if (protectedItems.contains(id)) {
                fail(chain.size(),id+" · 合成优先级中已禁用");
            return 0;
        }
        int result = Math.min(need, s.bag.getOrDefault(id,0));
        add(s.bag, id, -result);
        if (result == need) return result;
        int mark=shortfalls.size();
        Source src = source(id);
        if (src != null) {
            int count = Math.min(need-result, remaining(id,s));
            add(s.take, id, count);
            result += count;
            if (result == need) return result;
            shortfalls.add(id);
            if (src.bulk) {
                fail(chain.size(), id + " · " + (src.blocked.isEmpty() ? "大宗供货不足" : src.blocked));
                return result;
            }
        }
        if (noCraft.contains(id)) {
            fail(chain.size()+1, id+(id.equals(excludedSource)?" · 不合成列表，无法制作":
                    " · 不合成列表，仅可取现货，库存不足"));
            return result;
        }
        if (chain.size() >= 24 || !chain.add(id)) {
            if (issue.isEmpty()) issue = id + " · 配方循环或层级过深";
            return result;
        }
        try {
            List<Recipe> list = recipes.getOrDefault(id, List.of());
            Preference pref = preferences.get(id);
            boolean ranked=pref!=null && pref.ranked();
            boolean applies = !ranked && pref != null && list.stream().anyMatch(r -> r.allows(pref.item()));
            var enabled=ranked?pref.enabled():List.<String>of();
            if (ranked && enabled.isEmpty()) {
                fail(chain.size()+1,id+(id.equals(excludedSource)?" · 所有合成路线已禁用":
                        " · 所有合成路线已禁用，仅可取现货"));
                return result;
            }
            Set<String> excluded=protectedItems;
            if (ranked && !pref.blocked().isEmpty()) {
                excluded=new HashSet<>(protectedItems);
                for (String option:pref.blocked()) if (!option.contains("+")) excluded.add(option);
            }
            List<Candidate> available = new ArrayList<>();
            for (Recipe r : list) {
                if (!stations.contains(r.tool) || disabled.contains(r.name) || r.yield <= 0) continue;
                if (ranked) {
                    var candidate=rank(r,pref,enabled);
                    if (candidate!=null) available.add(candidate);
                } else available.add(new Candidate(r,applies && r.allows(pref.item())?0:1,r.slots));
            }
            if (available.isEmpty()) {
                String why = src != null && !src.blocked.isEmpty() ? src.blocked :
                        list.isEmpty() ? (src==null && !id.equals(excludedSource)?"未登记对应货位，且无可用合成配方":"库存不足且无可用合成配方") :
                        list.stream().noneMatch(r -> stations.contains(r.tool)) ? "没有可用工作站" :
                        "配方不可用或不符合选材规则";
                fail(chain.size(), id+" · "+why);
                return result;
            }
            while (result < need && budget > 0) {
                boolean success = false;
                available.sort(Comparator.comparingInt(Candidate::rank)
                        .thenComparingInt(c -> c.recipe.tool == Tool.CUTTER ? 0 : 1)
                        .thenComparingInt(c -> score(s,c)));
                int beforeDepth=causeDepth;
                String before=issue;
                int choices=shortfalls.size();
                for (Candidate candidate : available) {
                    var r=candidate.recipe;
                    if (--budget < 0) break;
                    if (attempt(s, candidate, pref, chain,excluded,chain.size()==1 && available.size()==1)) {
                        int use = Math.min(need-result, r.yield);
                        result += use;
                        add(s.bag, id, r.yield-use);
                        success = true;
                        restore(choices);
                        issue=before; causeDepth=beforeDepth;
                        break;
                    }
                }
                if (!success) break;
            }
            if (budget <= 0 && result < need) issue=id+" · 配方组合过多，请指定优先材料";
            if (result < need && issue.isEmpty()) fail(chain.size(),id+" · 材料不足");
            return result;
        } finally {
            if (result==need) restore(mark);
            chain.remove(id);
        }
    }
    private Candidate rank(Recipe recipe,Preference pref,List<String> enabled) {
        String route=recipe.route();
        if (route.contains("+") && pref.order().contains(route)) {
            int rank=enabled.indexOf(route);
            return rank<0?null:new Candidate(recipe,rank,recipe.slots);
        }
        // Restrict interchangeable ingredients, leaving mandatory slots (e.g. sticks) alone.
        var inputs=new ArrayList<List<String>>(recipe.slots.size());
        int rank=Integer.MAX_VALUE;
        for (var slot:recipe.slots) {
            if (Collections.disjoint(slot,pref.order())) {inputs.add(slot);continue;}
            var allowed=enabled.stream().filter(slot::contains).toList();
            if (allowed.isEmpty()) return null;
            rank=Math.min(rank,enabled.indexOf(allowed.getFirst()));
            inputs.add(allowed);
        }
        return rank==Integer.MAX_VALUE?null:new Candidate(recipe,rank,inputs);
    }
    private int score(State s, Candidate candidate) {
        int missing=0;
        for (var opts : candidate.inputs)
            if (!opts.isEmpty() && opts.stream().noneMatch(k -> s.bag.containsKey(k) || remaining(k,s)>0)) missing++;
        return missing;
    }
    private boolean attempt(State s, Candidate candidate, Preference pref, Set<String> chain,Set<String> protectedItems,
                            boolean diagnose) {
        Recipe r=candidate.recipe;
        State a = s.copy();
        List<String> slots = new ArrayList<>(Collections.nCopies(r.slots.size(),""));
        List<Integer> order = new ArrayList<>();
        for (int i=0;i<r.slots.size();i++) if (!r.slots.get(i).isEmpty()) order.add(i);
        if (order.isEmpty()) return false;
        // A required plank is also a possible input of another required item (a stick).
        // Reserve that plank first, so the stick recipe sees the surplus from the log.
        Set<String> upstream=new HashSet<>();
        for (int i:order) {
            List<String> opts=r.slots.get(i);
            if (opts.size()!=1) continue;
            for (Recipe sub:recipes.getOrDefault(opts.getFirst(),List.of()))
                for (var in:sub.slots) upstream.addAll(in);
        }
        order.sort(Comparator.<Integer>comparingInt(i -> r.slots.get(i).size())
                .thenComparingInt(i->upstream.contains(r.slots.get(i).getFirst())?0:1));
        // All repeated occurrences of an interchangeable ingredient must use
        // the same item for this application, even if another item is in the bag.
        Map<Set<String>,List<Integer>> groups=new LinkedHashMap<>();
        for (int i:order) groups.computeIfAbsent(Set.copyOf(r.slots.get(i)),k->new ArrayList<>()).add(i);
        Set<String> missing=null;
        for (var group : groups.values()) {
            List<String> options = new ArrayList<>(candidate.inputs.get(group.getFirst()));
            int count=group.size();
            var alternates=r.slots.get(group.getFirst());
            // A stocked choice must cover the entire application. Do not top up a
            // partial shelf via a cutter. Unstocked intermediates can still be made.
            boolean whole=count>1 && alternates.size()>1 && alternates.stream().anyMatch(id->source(id)!=null);
            if (pref==null || !pref.ranked()) options.sort(Comparator.<String>comparingInt(id -> pref!=null && id.equals(pref.item()) ? 0 : 1)
                    .thenComparingInt(id -> a.bag.containsKey(id) ? 0 : 1)
                    .thenComparingInt(id -> remaining(id,a)>0 ? 0 : 1)
                    .thenComparingInt(id -> slots.contains(id) ? 0 : 1));
            boolean ok=false;
            int d=causeDepth;
            String msg=issue;
            int mark=shortfalls.size();
            for (String opt : options) {
                if (--budget < 0) break;
                if (whole && (long)a.bag.getOrDefault(opt,0)+remaining(opt,a)<count) {
                    if (source(opt)!=null && !protectedItems.contains(opt)) shortfalls.add(opt);
                    continue;
                }
                State trial=options.size()==1?a:a.copy();
                if (pull(trial, opt, count, chain,protectedItems) == count) {
                    if (trial!=a) a.adopt(trial);
                    ok=true;
                    for (int i:group) slots.set(i,opt);
                    restore(mark);causeDepth=d; issue=msg; break;
                }
            }
            if (!ok) {
                if (whole) {
                    var allowed=options.stream().filter(k->!protectedItems.contains(k)).toList();
                    var known=allowed.stream().filter(k->source(k)!=null || a.bag.containsKey(k)).toList();
                    if (!allowed.isEmpty()) fail(chain.size(),"缺少同种原料 · "+String.join("、",known.isEmpty()?allowed:known)+
                            " · 每次需同一种 "+count+" 个，不能混用");
                    else fail(chain.size(),r.result+" · 可选原料已禁用");
                }
                // Only collect additional mandatory ingredients for a single
                // unambiguous recipe. Never merge failures of alternative routes.
                if (!diagnose || groups.size()==1 || budget<=0) return false;
                if (missing==null) missing=new LinkedHashSet<>();
                missing.add(issue.isBlank()?String.join("、",options)+" · 原料不足":issue);
                causeDepth=d;issue=msg;
            }
        }
        if (missing!=null) {fail(chain.size(),String.join("；",missing));return false;}
        a.craft(r,List.copyOf(slots));
        s.adopt(a);
        return true;
    }
}
