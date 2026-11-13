package avalon;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Credentials entered on the local game page, kept in memory for this server process. */
final class WebModelConfig {
    enum Provider {
        OPENCODE_GO("opencode_go", "OPENCODE_GO_CONFIGURED",
            List.of("mimo-v2.6-flash", "mimo-v2.5", "qwen3.8-flash", "minimax-m3.1-flash")),
        DEEPSEEK("deepseek", "DEEPSEEK_CONFIGURED", List.of("deepseek-flash")),
        GLM("glm", "GLM_CONFIGURED", List.of("glm-4.7-flash"));

        final String id, mode;
        final List<String> pool;
        Provider(String id, String mode, List<String> pool) {
            this.id=id;
            this.mode=mode;
            this.pool=pool;
        }
    }

    final Provider provider;
    final String key;

    WebModelConfig(String providerId, String input) {
        Provider selected=null;
        for(Provider option:Provider.values())if(option.id.equals(providerId))selected=option;
        if(selected==null)throw new IllegalArgumentException("请选择 API 服务");
        String trimmed=input==null?"":input.strip();
        if(trimmed.isEmpty() || trimmed.length()>512 || !trimmed.chars().allMatch(c->c>=33&&c<=126))
            throw new IllegalArgumentException("请输入有效格式的 API Key");
        this.provider=selected;
        this.key=trimmed;
    }

    List<String> seatModels(Random random, int seatCount) {
        List<String> pool=new ArrayList<>(provider.pool);
        Collections.shuffle(pool,random);
        List<String> models=new ArrayList<>(seatCount);
        for(int i=0;i<seatCount;i++)models.add(pool.get(i%pool.size()));
        return models;
    }
}
