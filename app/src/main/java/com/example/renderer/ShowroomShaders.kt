package com.example.renderer

import android.opengl.GLES30

internal object ShowroomShaders {

    val DEPTH_VERT = """
        #version 300 es
        layout(location = 0) in vec3 aPosition;
        uniform mat4 uLightMvp;
        void main() {
            gl_Position = uLightMvp * vec4(aPosition, 1.0);
        }
    """.trimIndent()

    val DEPTH_FRAG = """
        #version 300 es
        precision mediump float;
        void main() {
        }
    """.trimIndent()

    val VEHICLE_VERT = """
        #version 300 es
        layout(location = 0) in vec3 aPosition;
        layout(location = 1) in vec3 aNormal;
        layout(location = 2) in vec2 aTexCoord;

        uniform mat4 uModel;
        uniform mat4 uViewProj;
        uniform mat4 uLightMvp;

        out vec3 vWorldPos;
        out vec3 vNormal;
        out vec2 vTexCoord;
        out vec4 vShadowCoord;

        void main() {
            vec4 world = uModel * vec4(aPosition, 1.0);
            vWorldPos = world.xyz;
            vNormal = normalize(mat3(uModel) * aNormal);
            vTexCoord = aTexCoord;
            vShadowCoord = uLightMvp * world;
            gl_Position = uViewProj * world;
        }
    """.trimIndent()

    val VEHICLE_FRAG = """
        #version 300 es
        precision highp float;

        in vec3 vWorldPos;
        in vec3 vNormal;
        in vec2 vTexCoord;
        in vec4 vShadowCoord;

        uniform vec3 uCameraPos;
        uniform vec4 uBaseColor;
        uniform int uHasTexture;
        uniform sampler2D uDiffuseMap;
        uniform sampler2D uShadowMap;
        uniform int uMaterialType; // 0=paint, 1=glass, 2=chrome, 3=rubber, 4=emissive, 5=interior, 6=standard
        uniform vec3 uSkyTop;
        uniform vec3 uSkyBottom;

        out vec4 fragColor;

        float calcShadow(vec4 sc) {
            vec3 proj = sc.xyz / sc.w;
            proj = proj * 0.5 + 0.5;
            if (proj.z > 1.0 || proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0) {
                return 1.0;
            }
            float bias = 0.0025;
            float shadow = 0.0;
            vec2 texelSize = 1.0 / vec2(textureSize(uShadowMap, 0));
            for (int x = -1; x <= 1; ++x) {
                for (int y = -1; y <= 1; ++y) {
                    float pcfDepth = texture(uShadowMap, proj.xy + vec2(x, y) * texelSize).r;
                    shadow += (proj.z - bias > pcfDepth) ? 0.25 : 1.0;
                }
            }
            return shadow / 9.0;
        }

        vec3 studioEnv(vec3 R) {
            float up = clamp(R.y * 0.5 + 0.5, 0.0, 1.0);
            vec3 base = mix(uSkyBottom * 0.65, uSkyTop * 1.4, up);
            // Overhead softbox strips
            float strip1 = smoothstep(0.86, 0.96, R.y) * smoothstep(0.35, 0.0, abs(R.x));
            float strip2 = smoothstep(0.75, 0.90, R.y) * smoothstep(0.18, 0.0, abs(abs(R.x) - 0.55));
            float horizonGlow = pow(1.0 - abs(R.y), 4.0) * 0.35;
            return base + vec3(1.0, 0.97, 0.92) * (strip1 * 1.15 + strip2 * 0.85) + vec3(horizonGlow);
        }

        void main() {
            vec3 N = normalize(vNormal);
            vec3 V = normalize(uCameraPos - vWorldPos);
            if (!gl_FrontFacing) N = -N;

            vec4 tex = (uHasTexture == 1) ? texture(uDiffuseMap, vTexCoord) : vec4(1.0);
            vec3 albedo = (uHasTexture == 1) ? tex.rgb : uBaseColor.rgb;
            float alpha = (uHasTexture == 1) ? tex.a * uBaseColor.a : uBaseColor.a;

            float roughness = 0.45;
            float metallic = 0.1;
            float clearcoat = 0.0;

            if (uMaterialType == 0) { // Car paint
                roughness = 0.18;
                metallic = 0.35;
                clearcoat = 0.9;
            } else if (uMaterialType == 1) { // Glass
                roughness = 0.06;
                metallic = 0.1;
                clearcoat = 1.0;
                alpha = clamp(alpha, 0.28, 0.65);
            } else if (uMaterialType == 2) { // Chrome
                roughness = 0.09;
                metallic = 0.95;
                clearcoat = 0.7;
            } else if (uMaterialType == 3) { // Tire rubber
                roughness = 0.85;
                metallic = 0.0;
            } else if (uMaterialType == 5) { // Interior
                roughness = 0.65;
                metallic = 0.05;
            }

            vec3 L1 = normalize(vec3(0.45, 0.88, 0.38)); // Key light
            vec3 L2 = normalize(vec3(-0.75, 0.40, -0.55)); // Cool rim light
            vec3 H1 = normalize(L1 + V);
            vec3 H2 = normalize(L2 + V);

            float ndl1 = max(dot(N, L1), 0.0);
            float ndl2 = max(dot(N, L2), 0.0);
            float ndv = max(dot(N, V), 0.001);

            float shadow = calcShadow(vShadowCoord);

            float shininess = mix(128.0, 8.0, roughness);
            float spec1 = pow(max(dot(N, H1), 0.0), shininess) * mix(0.25, 1.4, 1.0 - roughness);
            float spec2 = pow(max(dot(N, H2), 0.0), shininess * 0.7) * 0.45;

            float fresnel = pow(1.0 - ndv, 4.5);
            vec3 R = reflect(-V, N);
            vec3 env = studioEnv(R);

            vec3 diffuse = albedo * (0.28 + 0.75 * ndl1 * shadow + 0.25 * ndl2);
            vec3 specColor = mix(vec3(1.0), albedo, metallic);
            vec3 specular = specColor * (spec1 * shadow + spec2);
            vec3 reflection = env * mix(0.08, 0.85, max(metallic, clearcoat * fresnel));

            vec3 color = diffuse * (1.0 - metallic * 0.55) + specular + reflection;
            if (uMaterialType == 4) { // Emissive light
                color += albedo * 0.55;
            }

            // Subtle tone mapping + gamma
            color = color / (color + vec3(0.85));
            color = pow(max(color, vec3(0.0)), vec3(1.0 / 2.1));
            fragColor = vec4(color, alpha);
        }
    """.trimIndent()

    val FLOOR_VERT = """
        #version 300 es
        layout(location = 0) in vec3 aPosition;
        uniform mat4 uViewProj;
        uniform mat4 uLightMvp;
        out vec3 vWorldPos;
        out vec4 vShadowCoord;
        void main() {
            vWorldPos = aPosition;
            vShadowCoord = uLightMvp * vec4(aPosition, 1.0);
            gl_Position = uViewProj * vec4(aPosition, 1.0);
        }
    """.trimIndent()

    val FLOOR_FRAG = """
        #version 300 es
        precision highp float;
        in vec3 vWorldPos;
        in vec4 vShadowCoord;
        uniform sampler2D uShadowMap;
        uniform vec3 uFloorColor;
        uniform vec3 uRingColor;
        uniform vec3 uSkyBottom;
        uniform float uTurntableRadius;
        out vec4 fragColor;

        float floorShadow(vec4 sc) {
            vec3 proj = sc.xyz / sc.w;
            proj = proj * 0.5 + 0.5;
            if (proj.z > 1.0 || proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0) {
                return 1.0;
            }
            float bias = 0.002;
            float sum = 0.0;
            vec2 texel = 1.0 / vec2(textureSize(uShadowMap, 0));
            for (int x = -2; x <= 2; ++x) {
                for (int y = -2; y <= 2; ++y) {
                    float d = texture(uShadowMap, proj.xy + vec2(x, y) * texel).r;
                    sum += (proj.z - bias > d) ? 0.18 : 1.0;
                }
            }
            return sum / 25.0;
        }

        void main() {
            float dist = length(vWorldPos.xz);
            float spotlight = exp(-dist * dist / (uTurntableRadius * uTurntableRadius * 2.4));
            float ringDist = abs(dist - uTurntableRadius);
            float ring = smoothstep(0.035, 0.005, ringDist) * 0.75;
            float innerRing = smoothstep(0.02, 0.004, abs(dist - uTurntableRadius * 0.72)) * 0.25;

            float shadow = floorShadow(vShadowCoord);
            vec3 base = mix(uSkyBottom * 0.85, uFloorColor * (0.75 + 0.55 * spotlight), spotlight);
            base = base * shadow;
            base = mix(base, uRingColor, clamp(ring + innerRing, 0.0, 0.8));

            float fade = smoothstep(uTurntableRadius * 4.5, uTurntableRadius * 1.4, dist);
            vec3 finalCol = mix(uSkyBottom, base, fade);
            fragColor = vec4(finalCol, 1.0);
        }
    """.trimIndent()

    fun compileProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        return shader
    }
}
