package com.yg.autostock;

import java.util.HashSet;
import java.util.Set;
import com.yg.autostock.Warehouse.Node;
import com.yg.autostock.Warehouse.P;

final class Station {
    P stand,box1,box2,box3,note,table,cutter;
    Node input1,input2,output;

    boolean complete() {
        if (stand==null || box1==null || box2==null || box3==null || note==null ||
                table==null || cutter==null || input1==null || input2==null || output==null) return false;
        try {validate();return true;}
        catch (IllegalArgumentException invalid) {return false;}
    }

    boolean contains(Node node) {
        return has(node,stand) || has(node,box1) || has(node,box2) || has(node,box3) ||
                has(node,note) || has(node,table) || has(node,cutter) ||
                overlaps(node,input1) || overlaps(node,input2) || overlaps(node,output);
    }

    private static boolean has(Node node,P point) {
        return point!=null && node.has(point);
    }

    private static boolean overlaps(Node node,Node chest) {
        return chest!=null && (has(node,chest.p()) || has(node,chest.other()));
    }

    void validate() {
        Set<P> used=new HashSet<>();
        for (var point:new P[]{stand,box1,box2,box3,note,table,cutter})
            if (point!=null) add(used,point);
        for (var chest:new Node[]{input1,input2,output}) {
            if (chest==null) continue;
            if (chest.p()==null) throw new IllegalArgumentException("合成站缺少箱子坐标");
            add(used,chest.p());
            if (chest.other()==null) continue;
            add(used,chest.other());
            var a=chest.p();
            var b=chest.other();
            if (a.y()!=b.y() || Math.abs((long)a.x()-b.x())+Math.abs((long)a.z()-b.z())!=1 ||
                    !Node.pair(a,b).equals(chest))
                throw new IllegalArgumentException("合成站的大箱子连接无效");
        }
    }

    private static void add(Set<P> used,P point) {
        if (Math.abs((long)point.x())>30000000 || Math.abs((long)point.z())>30000000 ||
                point.y()<-2048 || point.y()>2047)
            throw new IllegalArgumentException("合成站坐标越界 · "+point);
        if (!used.add(point)) throw new IllegalArgumentException("合成站点位重叠 · "+point);
    }

    Station copy() {
        var next=new Station();
        next.stand=stand;
        next.input1=input1;next.box1=box1;
        next.input2=input2;next.box2=box2;
        next.output=output;next.box3=box3;next.note=note;
        next.table=table;next.cutter=cutter;
        return next;
    }
}
