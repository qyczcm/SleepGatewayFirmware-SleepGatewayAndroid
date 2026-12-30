package cn.wavemill.sleepgateway;
import java.nio.file.*;
import java.util.Arrays;

public class WardFrameTest {
    public static void main(String[] args)throws Exception{
        byte[] all=Files.readAllBytes(Paths.get(args[0]));
        int[][] expected={{20,789,555,63,516},{20,789,238,140,820},{20,790,0,0,0},
            {65535,65535,255,2550,65535},{20,791,12,120,810}};
        int[] postures={0,4,4,4,4,0,1,2,3,4,5,6,15};
        String[] labels={"无人","仰卧","左侧卧","右侧卧","体动","体位异常","按压异常待核实","未知睡姿"};
        assert all.length==postures.length*80;
        for(int i=0;i<postures.length;i++){
            byte[] a=Arrays.copyOfRange(all,i*80,i*80+80);
            WardFrame f=WardFrame.parse(a);
            int[] wanted=i<expected.length?expected[i]:new int[]{257,1,26,120,810};
            assert f!=null && Arrays.equals(wanted,new int[]{f.gateway,f.sensor,f.pressure,f.resp10,f.heart10});
            assert f.posture==postures[i];
            if(i>=expected.length)assert labels[i-expected.length].equals(WardFrame.postureLabel(f.posture));
            assert WardFrame.parse(Arrays.copyOf(a,79))==null;
            for(int j=0;j<640;j++){
                a[j/8]^=1<<(j%8);
                assert WardFrame.parse(a)==null;
                a[j/8]^=1<<(j%8);
            }
        }
        assert WardFrame.number("65536")==0 && WardFrame.number("-1")==0 && WardFrame.number("00020")==20;
        System.out.println("Android: "+postures.length+" frames and "+postures.length*640+" bit corruption checks passed");
    }
}
