package dev.dingus.shop;
import java.lang.reflect.*;
public final class XpMathTest {
    private static Class<?> math;
    private static int assertions;
    static long call(String name,Class<?>[] types,Object... args) throws Exception {
        return ((Number)math.getMethod(name,types).invoke(null,args)).longValue();
    }
    static long levels(int level) throws Exception {return call("levelPoints",new Class<?>[]{int.class},level);}
    static void equal(long got,long expected,String name) {assertions++;if(got!=expected)throw new AssertionError(name+": expected "+expected+", got "+got);}
    static void rejects(String name,Class<?>[] types,Object...args) throws Exception {
        try {call(name,types,args);throw new AssertionError("Invalid input accepted: "+name);}
        catch(InvocationTargetException e){if(!(e.getCause() instanceof IllegalArgumentException))throw e;assertions++;}
    }
    public static void main(String[] args)throws Exception {
        try {math=Class.forName("dev.dingus.shop.XpMath");}
        catch(ClassNotFoundException e){throw new AssertionError("Fixed XP pricing is not implemented",e);}
        equal(levels(65),10670,"Totem floor");equal(levels(70),12895,"Mending floor");equal(levels(120),47520,"Netherite chestplate floor");
        equal(levels(16),352,"Level16");equal(levels(17),394,"Level17");equal(levels(31),1507,"Level31");equal(levels(32),1628,"Level32");
        for(int level:new int[]{0,1,15,16,17,30,31,32,70,1000,10000,20000}){
            long points=levels(level);
            equal(call("levelAt",new Class<?>[]{long.class},points),level,"Exact inverse "+level);
            equal(call("levelAt",new Class<?>[]{long.class},levels(level+1)-1),level,"Upper bar "+level);
            equal(call("barSize",new Class<?>[]{int.class},level),levels(level+1)-points,"Bar size "+level);
        }
        equal(call("sale",new Class<?>[]{long.class,int.class,int.class},10670L,1,1),5335,"Totem resale");
        equal(call("sale",new Class<?>[]{long.class,int.class,int.class},22L,64,640),110,"Ten stacks of wheat");
        equal(call("sale",new Class<?>[]{long.class,int.class,int.class},22L,64,1),0,"Fraction rounds down");
        rejects("levelPoints",new Class<?>[]{int.class},-1);rejects("levelAt",new Class<?>[]{long.class},-1L);
        rejects("sale",new Class<?>[]{long.class,int.class,int.class},550L,1,-1);
        rejects("sale",new Class<?>[]{long.class,int.class,int.class},550L,0,1);
        rejects("sale",new Class<?>[]{long.class,int.class,int.class},Long.MAX_VALUE,1,64);
        System.out.println("XP_MATH_PASS "+assertions+" assertions");
    }
}
