package com.yg.autostock;

import java.util.*;
import static com.yg.autostock.Warehouse.P;

/** Order independent withdrawals along warehouse aisles. The last leg goes to
 * the next workstation/packer. Baritone still decides how to walk each leg. */
final class PickupRoute {
    private static long distance(P a,P b) {
        return Math.abs((long)a.x()-b.x())+Math.abs((long)a.z()-b.z())+Math.abs((long)a.y()-b.y());
    }
    private static long last(P p,Collection<P> goals) {
        long min=Long.MAX_VALUE;
        for (P goal:goals) min=Math.min(min,distance(p,goal));
        return goals.isEmpty()?0:min;
    }
    // Break equal round-trip costs in favour of a shorter collection pass.
    // On a straight aisle this picks each shelf on the way past it.
    private record Cost(long total,long collecting) implements Comparable<Cost> {
        public int compareTo(Cost other) {
            int c=Long.compare(total,other.total);
            return c!=0?c:Long.compare(collecting,other.collecting);
        }
    }
    // A recipe, rename or case handoff can consume the same limited stock
    // as a projection line. Never move a withdrawal across such a boundary.
    static List<String> runs(List<String> lines,Map<String,P> stops,P start,Collection<P> goals) {
        var result=new ArrayList<String>(lines.size());
        var run=new LinkedHashMap<String,P>();
        for (String id:lines) {
            if (stops.containsKey(id)) run.put(id,stops.get(id));
            else {
                if (!run.isEmpty()) {result.addAll(order(run,start,goals));run.clear();}
                result.add(id);
            }
        }
        if (!run.isEmpty()) result.addAll(order(run,start,goals));
        return result;
    }
    static List<String> order(Map<String,P> stops,P start,Collection<P> goals) {
        var ids=new ArrayList<>(stops.keySet());
        if (ids.size()<2) return ids;
        if (ids.size()<=10) return shortest(ids,stops,start,goals);
        // Long projection lists are normally one or two aisles. Sweep each
        // primary axis in both directions, checking both orders of a T branch.
        List<String> best=List.copyOf(ids);
        Cost cost=cost(best,stops,start,goals);
        for (boolean xFirst:new boolean[]{true,false}) {
            Comparator<P> major=Comparator.comparingInt(xFirst?P::x:P::z);
            Comparator<P> minor=Comparator.comparingInt(xFirst?P::z:P::x);
            for (int side=0;side<2;side++) {
                var along=major.thenComparing(side==0?minor:minor.reversed()).thenComparingInt(P::y);
                ids.sort(Comparator.comparing(stops::get,along));
                for (int direction=0;direction<2;direction++) {
                    var candidate=cost(ids,stops,start,goals);
                    if (candidate.compareTo(cost)<0) {cost=candidate;best=List.copyOf(ids);}
                    Collections.reverse(ids);
                }
            }
        }
        return best;
    }
    private static Cost cost(List<String> ids,Map<String,P> stops,P p,Collection<P> goals) {
        long cost=0;
        for (String id:ids) {
            P next=stops.get(id);
            cost+=distance(p,next);
            p=next;
        }
        return new Cost(cost+last(p,goals),cost);
    }
    // For the small ingredient sets of a single batch, solve the open route
    // exactly, including the starting position and all eligible destinations.
    private static List<String> shortest(List<String> ids,Map<String,P> stops,P start,Collection<P> goals) {
        int n=ids.size(),all=(1<<n)-1;
        P[] points=ids.stream().map(stops::get).toArray(P[]::new);
        long[][] leg=new long[n][n];
        long[] costs=new long[(all+1)*n];
        Arrays.fill(costs,Long.MAX_VALUE);
        int[] from=new int[costs.length];
        for (int i=0;i<n;i++) {
            costs[(1<<i)*n+i]=distance(start,points[i]);
            for (int j=0;j<n;j++) leg[i][j]=distance(points[i],points[j]);
        }
        for (int mask=1;mask<all;mask++) for (int i=0;i<n;i++) {
            long prefix=costs[mask*n+i];
            if (prefix==Long.MAX_VALUE) continue;
            for (int j=0;j<n;j++) if ((mask&(1<<j))==0) {
                int next=(mask|(1<<j))*n+j;
                long sum=prefix+leg[i][j];
                if (sum<costs[next]) {costs[next]=sum;from[next]=i;}
            }
        }
        int end=0;
        Cost best=null;
        for (int i=0;i<n;i++) {
            long walk=costs[all*n+i];
            var cost=new Cost(walk+last(points[i],goals),walk);
            if (best==null || cost.compareTo(best)<0) {end=i;best=cost;}
        }
        var result=new ArrayDeque<String>();
        for (int mask=all;mask!=0;) {
            result.addFirst(ids.get(end));
            int previous=from[mask*n+end];
            mask^=1<<end;
            end=previous;
        }
        return List.copyOf(result);
    }
}
