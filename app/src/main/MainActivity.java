import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

/** Starter screen for the ReVideo editing project. */
public class MainActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView view = new TextView(this);
        view.setText("ReVideo\n\nMulti-track timeline\nParts / clips\nEffects: Blur, Noise, Sharpen\nAudio and subtitle sync\nFFmpeg export (implementation placeholder)");
        view.setPadding(32, 48, 32, 32);
        setContentView(view);
    }
}
