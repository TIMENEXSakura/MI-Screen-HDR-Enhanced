package android.content; import android.net.Uri;import android.os.Bundle;public abstract class ContentResolver {public abstract Bundle call(Uri uri,String method,String arg,Bundle extras);}
