package com.erp.intelligence;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
public final class Calculations {
 private Calculations() {}
 public static BigDecimal score(List<BigDecimal> values,List<Integer> weights){if(values.size()!=weights.size()||weights.stream().anyMatch(w->w<0)||weights.stream().mapToInt(Integer::intValue).sum()!=100)throw new IllegalArgumentException("Invalid weights"); BigDecimal sum=BigDecimal.ZERO;for(int i=0;i<values.size();i++){var v=values.get(i);if(v.signum()<0||v.compareTo(BigDecimal.valueOf(100))>0)throw new IllegalArgumentException("Invalid score");sum=sum.add(v.multiply(BigDecimal.valueOf(weights.get(i))));}return sum.divide(BigDecimal.valueOf(100),2,RoundingMode.HALF_UP);}
 public static BigDecimal allocation(BigDecimal cost,BigDecimal reserve){if(cost.signum()<0||reserve.signum()<0||reserve.compareTo(BigDecimal.valueOf(100))>0)throw new IllegalArgumentException("Invalid budget");return cost.multiply(BigDecimal.ONE.add(reserve.movePointLeft(2))).setScale(2,RoundingMode.HALF_UP);}
}
