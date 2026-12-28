package cn.wavemill.sleepgateway;
import java.nio.file.*;
import java.util.Arrays;

public class WardFrameTest {
    public static void main(String[] args)throws Exception{
        byte[] all=Files.readAllBytes(Paths.get(args[0]));
        int[][] expected={{20,789,555,63,516},{20,789,238,140,820},{20,790,0,0,0},
            {65535,65535,255,2550,65535},{20,791,12,120,810}};
        assert all.length==expected.length*80;
        for(int i=0;i<expected.length;i++){
            byte[] a=Arrays.copyOfRange(all,i*80,i*80+80);
            WardFrame f=WardFrame.parse(a);
            assert f!=null && Arrays.equals(expected[i],new int[]{f.gateway,f.sensor,f.pressure,f.resp10,f.heart10});
            assert WardFrame.parse(Arrays.copyOf(a,79))==null;
            for(int j=0;j<640;j++){
                a[j/8]^=1<<(j%8);
                assert WardFrame.parse(a)==null;
                a[j/8]^=1<<(j%8);
            }
        }
        assert WardFrame.number("65536")==0 && WardFrame.number("-1")==0 && WardFrame.number("00020")==20;
        System.out.println("Android: 5 frames and 3200 bit corruption checks passed");
    }
}
