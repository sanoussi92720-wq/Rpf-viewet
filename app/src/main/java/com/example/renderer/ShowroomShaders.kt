package com.example.renderer

import android.opengl.GLES30
import android.util.Log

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
        layout(location = 3) in vec4 aColor;

        uniform mat4 uModel;
        uniform mat4 uViewProj;
        uniform mat4 uLightMvp;

        out vec3 vWorldPos;
        out vec3 vNormal;
        out vec2 vTexCoord;
        out vec4 vShadowCoord;
        out vec4 vColor;

        void main() {
            vec4 world = uModel * vec4(aPosition, 1.0);
            vWorldPos = world.xyz;
            vNormal = normalize(mat3(uModel) * aNormal);
            vTexCoord = aTexCoord;
            vShadowCoord = uLightMvp * world;
            vColor = aColor;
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
        in vec4 vColor;

        uniform vec3 uCameraPos;
        uniform vec4 uBaseColor;
        uniform int uHasTexture;
        uniform int uHasNormalMap;
        uniform int uHasSpecMap;
        uniform int uHasDetailMap;
        uniform int uModulateColor; // 1 = multiply tex * uBaseColor (for detail/neutral paint maps), 0 = pure tex.rgb
        uniform int uAlphaCutout;   // 1 = cutout/decal/badge shader that discards low alpha
        uniform int uIsLivery;      // 1 = overlay tex.rgb over uBaseColor.rgb by tex.a
        uniform sampler2D uDiffuseMap;
        uniform sampler2D uShadowMap;
        uniform sampler2D uNormalMap;
        uniform sampler2D uSpecMap;
        uniform sampler2D uDetailMap;
        uniform vec2 uDetailTileUv;
        uniform float uBumpiness;
        uniform float uSpecularFactor;
        uniform float uSpecularFalloff;
        uniform float uEmissiveMult;
        uniform int uMaterialType; // 0=paint, 1=glass, 2=chrome, 3=rubber, 4=emissive, 5=interior, 6=standard, 7=dark_trim
        uniform vec3 uSkyTop;
        uniform vec3 uSkyBottom;

        out vec4 fragColor;

        float calcShadow(vec4 sc) {
            vec3 proj = sc.xyz / sc.w;
            proj = proj * 0.5 + 0.5;
            if (proj.z > 1.0 || proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0) {
                return 1.0;
            }
            float bias = 0.0022;
            float shadow = 0.0;
            vec2 texelSize = 1.0 / vec2(textureSize(uShadowMap, 0));
            for (int x = -1; x <= 1; ++x) {
                for (int y = -1; y <= 1; ++y) {
                    float pcfDepth = texture(uShadowMap, proj.xy + vec2(x, y) * texelSize).r;
                    shadow += (proj.z - bias > pcfDepth) ? 0.30 : 1.0;
                }
            }
            return shadow / 9.0;
        }

        vec3 perturbNormal(vec3 N, vec3 p, vec2 uv) {
            vec3 dp1 = dFdx(p);
            vec3 dp2 = dFdy(p);
            vec2 duv1 = dFdx(uv);
            vec2 duv2 = dFdy(uv);
            vec3 dp2perp = cross(dp2, N);
            vec3 dp1perp = cross(N, dp1);
            vec3 T = dp2perp * duv1.x + dp1perp * duv2.x;
            vec3 B = dp2perp * duv1.y + dp1perp * duv2.y;
            float invmax = inversesqrt(max(dot(T, T), dot(B, B)) + 1e-6);
            vec3 mapN = texture(uNormalMap, uv).xyz * 2.0 - 1.0;
            if (mapN.z < 0.05) {
                mapN.z = sqrt(max(1.0 - dot(mapN.xy, mapN.xy), 0.01));
            }
            mapN.xy *= clamp(uBumpiness, 0.1, 2.0);
            return normalize(mat3(T * invmax, B * invmax, N) * mapN);
        }

        vec3 studioEnv(vec3 R) {
            float up = clamp(R.y * 0.5 + 0.5, 0.0, 1.0);
            vec3 base = mix(uSkyBottom * 0.35, uSkyTop * 0.95, up);
            float strip1 = smoothstep(0.86, 0.97, R.y) * smoothstep(0.32, 0.0, abs(R.x));
            float strip2 = smoothstep(0.76, 0.92, R.y) * smoothstep(0.18, 0.0, abs(abs(R.x) - 0.55));
            float horizonGlow = pow(1.0 - abs(R.y), 5.0) * 0.05;
            return base + vec3(1.0, 0.97, 0.92) * (strip1 * 0.85 + strip2 * 0.55) + vec3(horizonGlow);
        }

        vec3 acesFilm(vec3 x) {
            float a = 2.51;
            float b = 0.03;
            float c = 2.43;
            float d = 0.59;
            float e = 0.14;
            return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
        }

        void main() {
            vec3 N = normalize(vNormal);
            if (!gl_FrontFacing) N = -N;
            if (uHasNormalMap == 1) {
                N = perturbNormal(N, vWorldPos, vTexCoord);
            }
            vec3 V = normalize(uCameraPos - vWorldPos);

            vec4 tex = (uHasTexture == 1) ? texture(uDiffuseMap, vTexCoord) : vec4(1.0);
            vec3 albedoSrgb;
            if (uHasTexture == 1) {
                if (uIsLivery == 1) {
                    albedoSrgb = mix(uBaseColor.rgb, tex.rgb, tex.a);
                } else {
                    albedoSrgb = (uModulateColor == 1) ? (tex.rgb * uBaseColor.rgb) : tex.rgb;
                }
            } else {
                albedoSrgb = uBaseColor.rgb;
            }
            if (uHasDetailMap == 1) {
                vec3 detailTex = texture(uDetailMap, vTexCoord * uDetailTileUv).rgb;
                albedoSrgb *= mix(vec3(1.0), detailTex * 1.45, 0.55);
            }

            // Apply grayscale Colour0 vertex AO while ignoring GTA damage/dirt channel masks
            float vcMax = max(vColor.r, max(vColor.g, vColor.b));
            float vcMin = min(vColor.r, min(vColor.g, vColor.b));
            float vertexAo = ((vcMax - vcMin) < 0.08 && vcMax > 0.01)
                ? mix(1.0, clamp(dot(vColor.rgb, vec3(0.3333)), 0.15, 1.0), 0.75)
                : 1.0;
            albedoSrgb *= vertexAo;

            float alpha = (uHasTexture == 1 && uIsLivery == 0) ? (tex.a * uBaseColor.a) : uBaseColor.a;

            if (uMaterialType != 1 && uAlphaCutout == 1 && alpha < 0.08) {
                discard;
            }
            if (uMaterialType != 1 && uAlphaCutout == 0) {
                alpha = 1.0;
            }

            // Convert sRGB color values into linear space before PBR lighting
            vec3 albedo = pow(max(albedoSrgb, vec3(0.0)), vec3(2.2));

            float specStrength = clamp(uSpecularFactor, 0.10, 1.80);
            float specRoughMod = 1.0;
            if (uHasSpecMap == 1) {
                vec3 specSample = texture(uSpecMap, vTexCoord).rgb;
                specStrength = clamp(specSample.r * uSpecularFactor, 0.05, 1.80);
                specRoughMod = specSample.g;
            }

            float roughness = 0.45;
            float metallic = 0.05;
            float clearcoat = 0.0;

            if (uMaterialType == 0) { // Dielectric clearcoat car paint (preserves deep black paint!)
                roughness = 0.14;
                metallic = 0.06;
                clearcoat = 0.95;
            } else if (uMaterialType == 1) { // Glass
                roughness = 0.05;
                metallic = 0.08;
                clearcoat = 1.0;
                alpha = clamp(alpha, 0.18, 0.76);
            } else if (uMaterialType == 2) { // Chrome / alloy
                roughness = 0.08;
                metallic = 0.94;
                clearcoat = 0.75;
            } else if (uMaterialType == 3) { // Tire rubber
                roughness = 0.88;
                metallic = 0.0;
                specStrength *= 0.35;
            } else if (uMaterialType == 5) { // Interior
                roughness = 0.72;
                metallic = 0.02;
                specStrength *= 0.55;
            } else if (uMaterialType == 7) { // Dark trim / carbon / shuts / plastic
                roughness = 0.62;
                metallic = 0.04;
                clearcoat = 0.05;
                specStrength *= 0.55;
            }

            if (uHasSpecMap == 1) {
                roughness = clamp(roughness + (1.0 - specRoughMod) * 0.35, 0.05, 0.95);
            }

            vec3 L1 = normalize(vec3(0.45, 0.88, 0.38));   // Key overhead
            vec3 L2 = normalize(vec3(-0.75, 0.42, -0.55)); // Cool fill/rim
            vec3 L3 = normalize(vec3(0.15, 0.25, -0.95));  // Front fill
            vec3 H1 = normalize(L1 + V);
            vec3 H2 = normalize(L2 + V);

            float ndl1 = max(dot(N, L1), 0.0);
            float ndl2 = max(dot(N, L2), 0.0);
            float ndl3 = max(dot(N, L3), 0.0);
            float ndv = max(dot(N, V), 0.001);

            float shadow = calcShadow(vShadowCoord);

            float falloffScale = clamp(uSpecularFalloff, 0.5, 2.2);
            float shininess = mix(150.0, 10.0, roughness) * falloffScale;
            float spec1 = pow(max(dot(N, H1), 0.0), shininess) * mix(0.16, 1.35, 1.0 - roughness) * specStrength;
            float spec2 = pow(max(dot(N, H2), 0.0), shininess * 0.7) * 0.34 * specStrength;

            float f0 = mix(0.04, 0.90, metallic);
            float schlickF = f0 + (1.0 - f0) * pow(1.0 - ndv, 5.0);
            float clearcoatF = 0.04 + 0.96 * pow(1.0 - ndv, 5.0);
            vec3 R = reflect(-V, N);
            vec3 env = studioEnv(R);

            vec3 diffuse = albedo * (0.14 + 0.96 * ndl1 * shadow + 0.22 * ndl2 + 0.16 * ndl3);
            vec3 specColor = mix(vec3(1.0), albedo, metallic);
            vec3 specular = specColor * (spec1 * shadow + spec2);
            float reflWeight = max(metallic * schlickF, clearcoat * clearcoatF);
            float maxRefl = mix(0.45, 0.85, metallic);
            vec3 reflection = env * mix(0.006, maxRefl, reflWeight) * mix(0.40, 1.0, clamp(specStrength, 0.0, 1.0));

            vec3 color = diffuse * (1.0 - metallic * 0.85) + specular + reflection;
            if (uMaterialType == 4) { // Emissive lights & dials
                color += albedo * max(uEmissiveMult, 0.85);
            }

            color = acesFilm(color * 1.12);
            color = pow(max(color, vec3(0.0)), vec3(1.0 / 2.2));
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
        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            Log.e("ShowroomShaders", "Program link error: ${GLES30.glGetProgramInfoLog(prog)}")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e("ShowroomShaders", "Shader compile error ($type): ${GLES30.glGetShaderInfoLog(shader)}")
        }
        return shader
    }
}
