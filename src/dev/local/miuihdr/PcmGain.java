package dev.local.miuihdr;

/** One scale factor on the interleaved PCM16 recording stream, after mixing
 * and before AAC. No playback controls, lookahead or channel remapping. */
final class PcmGain {
    static final String KEY="recording_gain_db";
    static final int MIN=-24,MAX=12;
    static int validOrZero(int db){return db>=MIN&&db<=MAX?db:0;}
    static String label(int db){return (db>0?"+":"")+db+" dB";}
    private final double multiplier;
    private byte[] scratch;
    PcmGain(int db){
        multiplier=Math.pow(10.0,validOrZero(db)/20.0);
    }
    // Called only by the corresponding recorder reader. The encoder consumes
    // 'count' bytes synchronously. Do not change Xiaomi's reusable read buffer.
    byte[] process(byte[] input,int count){
        if(multiplier==1||input==null||count<=0||count>input.length||(count&1)!=0)return input;
        if(scratch==null||scratch.length!=input.length)scratch=new byte[input.length];
        for(int i=0;i<count;i+=2){
            int sample=(input[i]&255)|(input[i+1]<<8);
            int value=(int)Math.round(sample*multiplier);
            value=Math.max(Short.MIN_VALUE,Math.min(Short.MAX_VALUE,value));
            scratch[i]=(byte)value;
            scratch[i+1]=(byte)(value>>8);
        }
        return scratch;
    }
}
