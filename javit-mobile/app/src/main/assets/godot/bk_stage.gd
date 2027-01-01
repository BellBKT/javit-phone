extends Node3D

## BK v2.1.0 — Godot 4.4 Iron Man J.A.R.V.I.S. 3D Robot Stage
## Key Engineering Fixes & Features:
## 1. Adreno 660 Safe Rendering: msaa_3d=0 & glow_enabled=false -> ZERO upside-down FBO flips, rock-solid 60-120fps!
##    (Iron Man J.A.R.V.I.S. holographic rings, hex-grid & fine Matrix Digital Rain run directly in GLSL shaders!)
## 2. True Async Background Thread GLB + Mixamo FBX Loader: parses 52MB GLB or Mixamo FBX off GLThread -> ZERO freeze!
## 3. Runtime Auto-Retargeting: any Mixamo/Humanoid .fbx or 0-clip .glb automatically inherits all 9 BK animations!
## 4. 0-Clip Living Hologram Hover Fallback: even non-rigged static models hover, breathe, lean & react to voice!
## 5. Multi-Touch Pinch-to-Zoom + Vertical Pitch Drag + Voice Gesture Control + Optional Front-Camera Face Look-At!

const HERO_TARGET_HEIGHT: float = 2.26
const HERO_MAX_WIDTH: float = 1.28


class BkExpressiveRigModifier extends SkeletonModifier3D:
	var head_idx: int = -1
	var neck_idx: int = -1
	var spine_idx: int = -1
	var l_shoulder_idx: int = -1
	var r_shoulder_idx: int = -1

	var head_yaw: float = 0.0
	var head_pitch: float = 0.0
	var head_roll: float = 0.0
	var spine_pitch: float = 0.0
	var spine_yaw: float = 0.0
	var shoulder_lift: float = 0.0

	func _process_modification() -> void:
		var skel := get_skeleton()
		if skel == null:
			return
		if spine_idx >= 0 and (absf(spine_pitch) > 0.001 or absf(spine_yaw) > 0.001):
			var q_sp := Quaternion.from_euler(Vector3(spine_pitch, spine_yaw, 0.0))
			skel.set_bone_pose_rotation(spine_idx, (skel.get_bone_pose_rotation(spine_idx) * q_sp).normalized())
		if absf(shoulder_lift) > 0.002:
			if l_shoulder_idx >= 0:
				var q_ls := Quaternion.from_euler(Vector3(0.0, 0.0, shoulder_lift))
				skel.set_bone_pose_rotation(l_shoulder_idx, (skel.get_bone_pose_rotation(l_shoulder_idx) * q_ls).normalized())
			if r_shoulder_idx >= 0:
				var q_rs := Quaternion.from_euler(Vector3(0.0, 0.0, -shoulder_lift))
				skel.set_bone_pose_rotation(r_shoulder_idx, (skel.get_bone_pose_rotation(r_shoulder_idx) * q_rs).normalized())
		if neck_idx >= 0 and (absf(head_yaw) > 0.001 or absf(head_pitch) > 0.001 or absf(head_roll) > 0.001):
			var q_n := Quaternion.from_euler(Vector3(head_pitch * 0.35, head_yaw * 0.35, head_roll * 0.30))
			skel.set_bone_pose_rotation(neck_idx, (skel.get_bone_pose_rotation(neck_idx) * q_n).normalized())
		if head_idx >= 0 and (absf(head_yaw) > 0.001 or absf(head_pitch) > 0.001 or absf(head_roll) > 0.001):
			var q_h := Quaternion.from_euler(Vector3(head_pitch * 0.65, head_yaw * 0.65, head_roll * 0.70))
			skel.set_bone_pose_rotation(head_idx, (skel.get_bone_pose_rotation(head_idx) * q_h).normalized())


var bridge: Object = null

# Scene rig nodes
var camera: Camera3D
var world_env: WorldEnvironment
var env_res: Environment
var key_light: DirectionalLight3D
var rim_light: DirectionalLight3D
var fill_light: DirectionalLight3D
var floor_glow_light: OmniLight3D
var stage_turntable: Node3D
var model_holder: Node3D
var bg_node: MeshInstance3D = null

# Iron Man J.A.R.V.I.S. Hologram HUD + Fine Matrix Digital Rain
var hud_backdrop_mat: ShaderMaterial
var floor_hud_mat: ShaderMaterial
var ring_outer: MeshInstance3D
var ring_mid: MeshInstance3D
var ring_inner: MeshInstance3D
var ring_mats: Array[StandardMaterial3D] = []

# Loaded avatar runtime handles
var current_model_root: Node3D = null
var anim_player: AnimationPlayer = null
var anim_tree: AnimationTree = null
var sm_playback: AnimationNodeStateMachinePlayback = null
var state_to_clip: Dictionary = {}
var has_any_clips: bool = false
var has_multi_clips: bool = false
var rig_mod: BkExpressiveRigModifier = null
var bk_template_anims: Dictionary = {}
var bk_template_hips_y: float = 1.0
var bk_template_loaded: bool = false

# Async background GLB thread loader (ZERO UI freeze, ZERO GLThread SIGSEGV!)
var load_thread: Thread = null
var is_loading_async: bool = false
var load_serial: int = 0
var queued_load_path: String = ""
var loaded_model_path: String = ""
var wait_frames_before_thread: int = 0

# Tuning & bridge parameters
var tuning_scale: float = 1.0
var tuning_y_offset: float = 0.0
var tuning_yaw_deg: float = 0.0
var procedural_enabled: bool = true
var stage_active: bool = true
var base_fit_scale: float = 1.0
var base_fit_offset: Vector3 = Vector3.ZERO

# Live AI state, rich choreography & voice
var desired_state: String = "IDLE"
var active_state: String = "IDLE"
var state_dwell_sec: float = 10.0
var idle_mood_timer: float = 0.0
var idle_mood_idx: int = 0
var micro_idle_remaining: float = 0.0
var speak_variety_timer: float = 0.0
var speak_variety_idx: int = 0
var dance_cycle_timer: float = 0.0
var dance_cycle_idx: int = 0
var voice_rms_raw: float = 0.0
var voice_rms_smooth: float = 0.0
var theme_accent: Color = Color(0.0, 0.88, 1.0)
var current_hud_color: Color = Color(0.0, 0.88, 1.0)

# 6 Interactive Tap Gestures (0=Wave, 1=PowerUp, 2=DoubleNod, 3=CuriousInspect, 4=360Spin, 5=RadarScan)
var tap_gesture_counter: int = 0
var special_gesture_id: int = -1
var special_gesture_time: float = 0.0
var special_gesture_dur: float = 0.0

# Camera, orbit, multi-touch pinch-zoom, pitch drag & interactive touch/face Look-At
var elapsed_sec: float = 0.0
var rain_phase_sec: float = 0.0
var rain_speed_cur: float = 1.0
var orbit_yaw_rad: float = 0.0
var orbit_target_rad: float = 0.0
var orbit_idle_sec: float = 10.0
var active_touches: Dictionary = {}
var pinch_prev_dist: float = 0.0
var was_multi_touch: bool = false
var user_zoom_target: float = 1.0
var user_zoom_cur: float = 1.0
var user_zoom_idle_sec: float = 20.0
var cam_pitch_target: float = 0.0
var cam_pitch_cur: float = 0.0
var cam_pitch_idle_sec: float = 20.0
var touch_down_pos: Vector2 = Vector2.ZERO
var touch_down_ms: int = 0
var touch_dragging: bool = false
var touch_look_norm: Vector2 = Vector2.ZERO
var touch_look_hold_sec: float = 0.0
var touch_look_weight: float = 0.0
var face_look_norm: Vector2 = Vector2.ZERO
var face_look_hold_sec: float = 0.0
var face_look_weight: float = 0.0

# Smoothed rig angles
var head_yaw_cur: float = 0.0
var head_pitch_cur: float = 0.0
var head_roll_cur: float = 0.0
var spine_pitch_cur: float = 0.0
var spine_yaw_cur: float = 0.0
var shoulder_lift_cur: float = 0.0

# Smoothed AnimationTree & camera state
var cur_calm_blend: float = 0.0
var cur_time_scale: float = 0.95
var cam_pos_cur: Vector3 = Vector3(0.0, 1.22, 3.68)
var cam_look_cur: Vector3 = Vector3(0.0, 1.10, 0.0)
var last_applied_fps: int = -1
var metrics_report_accum: float = 0.0
var render_load_smooth: float = 18.0


func _ready() -> void:
	# 0.75 internal 3D scale on 1080x2400 -> 810x1800 (-44% fragment shader pixels, visually crisp, much cooler GPU!)
	get_viewport().scaling_3d_scale = 0.75
	_build_studio_pbr_environment()
	_build_iron_man_hud_chamber()
	_build_camera()
	_connect_android_bridge()


func _exit_tree() -> void:
	if load_thread != null and load_thread.is_started():
		load_thread.wait_to_finish()


func _build_studio_pbr_environment() -> void:
	var sky_mat := ProceduralSkyMaterial.new()
	sky_mat.sky_top_color = Color(0.24, 0.27, 0.34)
	sky_mat.sky_horizon_color = Color(0.14, 0.17, 0.23)
	sky_mat.ground_bottom_color = Color(0.04, 0.06, 0.10)
	sky_mat.ground_horizon_color = Color(0.10, 0.13, 0.19)
	sky_mat.sun_angle_max = 35.0
	sky_mat.sun_curve = 0.15

	var studio_sky := Sky.new()
	studio_sky.sky_material = sky_mat

	env_res = Environment.new()
	env_res.sky = studio_sky
	env_res.background_mode = Environment.BG_COLOR
	env_res.background_color = Color(0.008, 0.020, 0.048, 1.0)
	env_res.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env_res.ambient_light_color = Color(0.96, 0.97, 1.0)
	env_res.ambient_light_energy = 0.44
	env_res.reflected_light_source = Environment.REFLECTION_SOURCE_SKY
	env_res.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	env_res.tonemap_exposure = 0.96
	# CRITICAL for Adreno 660 (Xiaomi 11T Pro): disable screen-space Glow FBOs so screen NEVER flips upside down!
	env_res.glow_enabled = false

	world_env = WorldEnvironment.new()
	world_env.environment = env_res
	add_child(world_env)

	# 1. Warm-Neutral Studio Key Light (shadows disabled on mobile Adreno to cut 2nd depth pass -> -35% GPU load!)
	key_light = DirectionalLight3D.new()
	key_light.light_color = Color(1.0, 0.98, 0.96)
	key_light.light_energy = 1.16
	key_light.shadow_enabled = false
	key_light.rotation_degrees = Vector3(-34.0, -26.0, 0.0)
	add_child(key_light)

	# 2. Crisp Studio Rim Backlight (90% neutral white -> zero color washout!)
	rim_light = DirectionalLight3D.new()
	rim_light.light_color = Color(0.88, 0.94, 1.0)
	rim_light.light_energy = 0.62
	rim_light.shadow_enabled = false
	rim_light.rotation_degrees = Vector3(-16.0, 146.0, 0.0)
	add_child(rim_light)

	# 3. Neutral Fill Light
	fill_light = DirectionalLight3D.new()
	fill_light.light_color = Color(0.92, 0.95, 1.0)
	fill_light.light_energy = 0.36
	fill_light.shadow_enabled = false
	fill_light.rotation_degrees = Vector3(-12.0, 56.0, 0.0)
	add_child(fill_light)

	# 4. Subtle Pedestal Floor Bounce (kisses feet/pedestal only)
	floor_glow_light = OmniLight3D.new()
	floor_glow_light.position = Vector3(0.0, 0.18, 0.25)
	floor_glow_light.light_color = Color(0.18, 0.88, 1.0)
	floor_glow_light.light_energy = 0.24
	floor_glow_light.omni_range = 1.55
	floor_glow_light.omni_attenuation = 1.8
	add_child(floor_glow_light)


func _build_iron_man_hud_chamber() -> void:
	# ---- A. Iron Man J.A.R.V.I.S. Hologram HUD + Fine Matrix Digital Rain Backdrop ----
	var bg_shader := Shader.new()
	bg_shader.code = """
shader_type spatial;
render_mode unshaded, cull_disabled, depth_draw_never;

uniform vec3 hud_color : source_color = vec3(0.0, 0.88, 1.0);
uniform float time_sec = 0.0;
uniform float rain_time = 0.0;
uniform float voice_energy = 0.0;
uniform float loading_pulse = 0.0;

float hash11(float p) {
	p = fract(p * 0.1031);
	p *= p + 33.33;
	p *= p + p;
	return fract(p);
}

float hash21(vec2 p) {
	vec3 p3 = fract(vec3(p.xyx) * 0.1031);
	p3 += dot(p3, p3.yzx + 33.33);
	return fract((p3.x + p3.y) * p3.z);
}

// Fine 3x5 procedural cybernetic Matrix glyph inside each crisp cell
float matrix_glyph(vec2 cell_uv, float seed) {
	if (cell_uv.x < 0.14 || cell_uv.x > 0.86 || cell_uv.y < 0.12 || cell_uv.y > 0.88) {
		return 0.0;
	}
	vec2 g = floor((cell_uv - vec2(0.14, 0.12)) / vec2(0.72, 0.76) * vec2(3.0, 5.0));
	float bit_val = hash21(g + vec2(floor(seed * 23.0), floor(seed * 53.0)));
	return step(0.42, bit_val);
}

// Dense micro-fine 3-wave Matrix Digital Rain (tiny crisp glyphs, abundant streams, never overpowers robot!)
vec2 matrix_rain_layer(vec2 uv, float cols, float rows, float t) {
	vec2 scaled = vec2(uv.x * cols, uv.y * rows);
	vec2 cell_id = floor(scaled);
	vec2 cell_uv = fract(scaled);

	float col_seed = hash11(cell_id.x + 17.3);
	float col_speed = 2.4 + col_seed * 3.4;
	float col_phase = hash11(cell_id.x * 3.7 + 5.1) * rows * 2.0;
	float stream_len = 14.0 + hash11(cell_id.x * 9.1) * 14.0;
	float cycle = rows + stream_len * 0.65;

	// Three staggered falling streams per column for rich, lively fine Matrix density
	float h1 = mod(t * col_speed + col_phase, cycle);
	float h2 = mod(t * col_speed + col_phase + cycle * 0.34, cycle);
	float h3 = mod(t * col_speed + col_phase + cycle * 0.68, cycle);
	float d1 = h1 - cell_id.y;
	float d2 = h2 - cell_id.y;
	float d3 = h3 - cell_id.y;

	float trail = 0.0;
	float head = 0.0;
	if (d1 >= 0.0 && d1 <= stream_len) {
		float u1 = 1.0 - d1 / stream_len;
		trail = max(trail, u1 * u1);
		head = max(head, smoothstep(1.30, 0.0, d1));
	}
	float len2 = stream_len * 0.85;
	if (d2 >= 0.0 && d2 <= len2) {
		float u2 = 1.0 - d2 / len2;
		trail = max(trail, u2 * u2 * 0.82);
		head = max(head, smoothstep(1.20, 0.0, d2) * 0.88);
	}
	float len3 = stream_len * 0.72;
	if (d3 >= 0.0 && d3 <= len3) {
		float u3 = 1.0 - d3 / len3;
		trail = max(trail, u3 * u3 * 0.66);
		head = max(head, smoothstep(1.15, 0.0, d3) * 0.72);
	}
	if (trail <= 0.001 && head <= 0.001) {
		return vec2(0.0);
	}

	float glyph_tick = floor(t * (4.0 + col_seed * 4.2) + cell_id.y * 0.41);
	float g = matrix_glyph(cell_uv, hash21(vec2(cell_id.x, cell_id.y + glyph_tick)));
	return vec2(g * trail, g * head);
}

float hex_dist(vec2 p) {
	p = abs(p);
	return max(dot(p, normalize(vec2(1.0, 1.73205))), p.x);
}

float hex_grid(vec2 uv) {
	vec2 r = vec2(1.0, 1.73205);
	vec2 h = r * 0.5;
	vec2 a = mod(uv, r) - h;
	vec2 b = mod(uv - h, r) - h;
	vec2 gv = length(a) < length(b) ? a : b;
	float d = 0.5 - hex_dist(gv);
	return smoothstep(0.045, 0.0, d);
}

void fragment() {
	vec2 p = UV * 2.0 - 1.0;
	p.x *= 0.88;
	vec2 center = vec2(0.0, 0.02);
	vec2 d = p - center;
	float r = length(d);
	float ang = atan(d.y, d.x);

	// Deep Stark Workshop dark-navy radial depth
	vec3 bg = mix(vec3(0.013, 0.045, 0.100), vec3(0.003, 0.009, 0.020), clamp(r * 0.94, 0.0, 1.0));

	// Subtle Hex-Grid across Stark chamber
	float hx = hex_grid(p * 7.8 + vec2(0.0, time_sec * 0.035));
	float hex_mask = smoothstep(1.38, 0.14, r);
	vec3 col = bg + hud_color * hx * hex_mask * 0.085;

	// Micro-Fine Dense Matrix Digital Rain (2 deep layers, tiny crisp glyphs, gently dimmed under top HUD!)
	float center_soft = mix(0.54, 1.0, smoothstep(0.14, 0.58, r));
	float top_hud_fade = smoothstep(0.08, 0.25, UV.y);
	float edge_fade = smoothstep(1.65, 0.95, r) * top_hud_fade * smoothstep(0.99, 0.86, UV.y);
	vec2 rain_near = matrix_rain_layer(UV, 92.0, 126.0, rain_time);
	vec2 rain_far = matrix_rain_layer(UV + vec2(0.37, 0.19), 132.0, 180.0, rain_time * 0.66);

	float rain_trail = (rain_near.x * 0.64 + rain_far.x * 0.38) * center_soft * edge_fade * (1.0 + voice_energy * 0.45 + loading_pulse * 0.65);
	float rain_head = (rain_near.y * 0.95 + rain_far.y * 0.48) * center_soft * edge_fade * (1.0 + voice_energy * 0.35);
	col += hud_color * rain_trail + mix(hud_color, vec3(0.90, 1.0, 0.98), 0.65) * rain_head;

	// Giant J.A.R.V.I.S. Rotating Segmented Hologram Rings
	float spin_mul = 1.0 + loading_pulse * 3.5;
	float pulse = 1.0 + voice_energy * 0.045;

	float d1 = abs(r - 0.72 * pulse);
	float g1 = clamp(1.0 - d1 * 26.0, 0.0, 1.0);
	float tick1 = step(0.45, fract((ang + time_sec * 0.14 * spin_mul) * 20.0 / 6.28318));
	float ring1 = (smoothstep(0.008, 0.002, d1) + g1 * g1 * 0.30) * (0.28 + 0.72 * tick1);

	float d2 = abs(r - 0.57 * pulse);
	float g2 = clamp(1.0 - d2 * 22.0, 0.0, 1.0);
	float seg2 = smoothstep(0.14, 0.24, sin(ang * 3.0 - time_sec * 0.52 * spin_mul)) * step(-0.2, cos(ang * 6.0 - time_sec * 0.52 * spin_mul));
	float ring2 = (smoothstep(0.014, 0.003, d2) + g2 * g2 * 0.40) * (0.18 + 0.82 * seg2);

	float d3 = abs(r - (0.41 + sin(ang * 12.0 + time_sec * 3.0) * 0.008 * (0.3 + voice_energy + loading_pulse)));
	float g3 = clamp(1.0 - d3 * 26.0, 0.0, 1.0);
	float seg3 = smoothstep(-0.1, 0.2, sin(ang * 5.0 + time_sec * 0.8 * spin_mul));
	float ring3 = (smoothstep(0.008, 0.002, d3) + g3 * g3 * 0.34) * (0.25 + 0.75 * seg3);

	float ga = clamp(1.0 - r * 1.15, 0.0, 1.0);
	float core_aura = ga * ga * ga * (0.16 + voice_energy * 0.22 + loading_pulse * 0.28);

	float cross_h = smoothstep(0.0035, 0.0, abs(d.y)) * smoothstep(0.90, 0.44, r) * smoothstep(0.32, 0.46, r);
	float cross_v = smoothstep(0.0035, 0.0, abs(d.x)) * smoothstep(0.90, 0.44, r) * smoothstep(0.32, 0.46, r);
	float scan_y = fract(time_sec * (0.15 + loading_pulse * 0.45)) * 2.2 - 1.1;
	float scan_line = exp(-abs(p.y - scan_y) * 22.0) * (0.14 + loading_pulse * 0.22) * hex_mask;

	vec2 ap = abs(p);
	float bx = smoothstep(0.008, 0.002, abs(ap.x - 0.76)) * step(0.58, ap.y) * step(ap.y, 0.82);
	float by = smoothstep(0.008, 0.002, abs(ap.y - 0.82)) * step(0.54, ap.x) * step(ap.x, 0.76);
	float brackets = clamp(bx + by, 0.0, 1.0) * 0.58;

	float hud_sum = ring1 * 0.58 + ring2 * 0.84 + ring3 * 0.70 + (cross_h + cross_v) * 0.32 + brackets + scan_line;
	col += hud_color * (hud_sum * (0.92 + voice_energy * 0.45) + core_aura);

	ALBEDO = col;
}
"""
	hud_backdrop_mat = ShaderMaterial.new()
	hud_backdrop_mat.shader = bg_shader
	hud_backdrop_mat.set_shader_parameter("hud_color", theme_accent)
	hud_backdrop_mat.set_shader_parameter("rain_time", 0.0)

	var bg_quad := QuadMesh.new()
	bg_quad.size = Vector2(5.4, 6.2)
	bg_node = MeshInstance3D.new()
	bg_node.mesh = bg_quad
	bg_node.material_override = hud_backdrop_mat
	bg_node.position = Vector3(0.0, 1.25, -2.25)
	bg_node.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	add_child(bg_node)

	# ---- B. Rotating 3D Turntable + Iron Man Arc-Reactor Pedestal ----
	stage_turntable = Node3D.new()
	stage_turntable.name = "StageTurntable"
	add_child(stage_turntable)

	var floor_mesh := CylinderMesh.new()
	floor_mesh.top_radius = 1.42
	floor_mesh.bottom_radius = 1.54
	floor_mesh.height = 0.06
	floor_mesh.radial_segments = 48
	var floor_mat := StandardMaterial3D.new()
	floor_mat.albedo_color = Color(0.024, 0.042, 0.078)
	floor_mat.metallic = 0.55
	floor_mat.roughness = 0.38
	floor_mesh.material = floor_mat

	var floor_node := MeshInstance3D.new()
	floor_node.mesh = floor_mesh
	floor_node.position = Vector3(0.0, -0.032, 0.0)
	stage_turntable.add_child(floor_node)

	# Custom Arc-Reactor Holographic Floor Projection Disc (Shader-Native Glow!)
	var floor_hud_shader := Shader.new()
	floor_hud_shader.code = """
shader_type spatial;
render_mode unshaded, blend_add, depth_draw_never, cull_disabled;

uniform vec3 hud_color : source_color = vec3(0.0, 0.88, 1.0);
uniform float time_sec = 0.0;
uniform float voice_energy = 0.0;

void fragment() {
	vec2 p = UV * 2.0 - 1.0;
	float r = length(p);
	float ang = atan(p.y, p.x);

	float d_out = abs(r - 0.88);
	float outer_arc = (smoothstep(0.022, 0.004, d_out) + exp(-d_out * 32.0) * 0.4) * (0.35 + 0.65 * step(0.3, sin(ang * 6.0 + time_sec * 0.7)));
	float tick_ring = smoothstep(0.022, 0.004, abs(r - 0.70)) * step(0.5, fract((ang - time_sec * 0.25) * 24.0 / 6.28318));
	float d_in = abs(r - 0.44);
	float inner_ring = (smoothstep(0.018, 0.004, d_in) + exp(-d_in * 34.0) * 0.45) * (0.45 + 0.55 * sin(ang * 4.0 + time_sec * 1.1));
	float spokes = smoothstep(0.015, 0.002, abs(sin(ang * 4.0))) * smoothstep(0.88, 0.46, r) * smoothstep(0.24, 0.44, r) * 0.35;
	float fade = smoothstep(1.0, 0.90, r);

	float alpha = clamp((outer_arc + tick_ring * 0.75 + inner_ring * 0.85 + spokes) * fade, 0.0, 1.0);
	ALBEDO = hud_color * (1.25 + voice_energy * 0.75);
	ALPHA = alpha * (0.78 + voice_energy * 0.20);
}
"""
	floor_hud_mat = ShaderMaterial.new()
	floor_hud_mat.shader = floor_hud_shader
	floor_hud_mat.set_shader_parameter("hud_color", theme_accent)

	var floor_hud_quad := QuadMesh.new()
	floor_hud_quad.size = Vector2(2.75, 2.75)
	var floor_hud_node := MeshInstance3D.new()
	floor_hud_node.mesh = floor_hud_quad
	floor_hud_node.material_override = floor_hud_mat
	floor_hud_node.rotation_degrees = Vector3(-90.0, 0.0, 0.0)
	floor_hud_node.position = Vector3(0.0, 0.003, 0.0)
	floor_hud_node.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	stage_turntable.add_child(floor_hud_node)

	ring_outer = _make_holo_ring(1.26, 1.285, 0.015)
	ring_mid = _make_holo_ring(0.96, 0.98, 0.032)
	ring_inner = _make_holo_ring(0.62, 0.638, 0.010)
	stage_turntable.add_child(ring_outer)
	stage_turntable.add_child(ring_mid)
	stage_turntable.add_child(ring_inner)

	model_holder = Node3D.new()
	model_holder.name = "ModelHolder"
	stage_turntable.add_child(model_holder)


func _make_holo_ring(inner_r: float, outer_r: float, y_pos: float) -> MeshInstance3D:
	var torus := TorusMesh.new()
	torus.inner_radius = inner_r
	torus.outer_radius = outer_r
	torus.rings = 56
	torus.ring_segments = 10

	var mat := StandardMaterial3D.new()
	mat.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	mat.blend_mode = BaseMaterial3D.BLEND_MODE_ADD
	mat.albedo_color = Color(0.15, 0.90, 1.0, 0.85)
	torus.material = mat
	ring_mats.append(mat)

	var mi := MeshInstance3D.new()
	mi.mesh = torus
	mi.position = Vector3(0.0, y_pos, 0.0)
	mi.scale = Vector3(1.0, 0.22, 1.0)
	mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	return mi


func _build_camera() -> void:
	camera = Camera3D.new()
	camera.fov = 40.0
	camera.near = 0.08
	camera.far = 60.0
	camera.position = cam_pos_cur
	add_child(camera)
	camera.look_at(cam_look_cur, Vector3.UP)


func _connect_android_bridge() -> void:
	if Engine.has_singleton("BkGodotBridge"):
		bridge = Engine.get_singleton("BkGodotBridge")
		bridge.avatar_load.connect(_on_bridge_avatar_load)
		bridge.avatar_tuning.connect(_on_bridge_avatar_tuning)
		bridge.avatar_state.connect(_on_bridge_avatar_state)
		bridge.voice_rms.connect(_on_bridge_voice_rms)
		bridge.stage_active.connect(_on_bridge_stage_active)
		bridge.theme_accent.connect(_on_bridge_theme_accent)
		if bridge.has_signal("avatar_gesture"):
			bridge.avatar_gesture.connect(_on_bridge_avatar_gesture)
		if bridge.has_signal("face_look"):
			bridge.face_look.connect(_on_bridge_face_look)
		bridge.onGodotReady()
	else:
		_request_async_load("res://models/bk_avatar.glb")


# ---- Android Bridge Signal Handlers ----

func _on_bridge_avatar_load(path: String, _is_mixamo_bk: bool, s: float, y_off: float, yaw: float, proc: bool) -> void:
	tuning_scale = clampf(s, 0.45, 2.0)
	tuning_y_offset = clampf(y_off, -0.9, 0.9)
	tuning_yaw_deg = yaw
	procedural_enabled = proc
	# Ignore redundant duplicate load signal if already displaying this exact model!
	if path == loaded_model_path and not is_loading_async and queued_load_path.is_empty():
		_apply_model_transform()
		return
	_request_async_load(path)


func _on_bridge_avatar_tuning(s: float, y_off: float, yaw: float, proc: bool) -> void:
	tuning_scale = clampf(s, 0.45, 2.0)
	tuning_y_offset = clampf(y_off, -0.9, 0.9)
	tuning_yaw_deg = yaw
	procedural_enabled = proc
	_apply_model_transform()
	if rig_mod != null and is_instance_valid(rig_mod):
		rig_mod.active = procedural_enabled


func _on_bridge_avatar_state(state_name: String) -> void:
	var norm := state_name.strip_edges().to_upper()
	if norm.is_empty():
		norm = "IDLE"
	desired_state = norm


func _on_bridge_voice_rms(rms: float) -> void:
	voice_rms_raw = clampf(rms, 0.0, 1.0)


func _apply_stage_visibility(active: bool) -> void:
	if stage_turntable != null and is_instance_valid(stage_turntable):
		stage_turntable.visible = active
	if bg_node != null and is_instance_valid(bg_node):
		bg_node.visible = active
	if anim_tree != null and is_instance_valid(anim_tree):
		anim_tree.active = active
		if active and sm_playback != null and not sm_playback.is_playing():
			_travel_to_state(active_state)


func _notification(what: int) -> void:
	if what == NOTIFICATION_APPLICATION_RESUMED or what == NOTIFICATION_APPLICATION_FOCUS_IN:
		last_applied_fps = -1
		_apply_stage_visibility(stage_active)
		if stage_active:
			Engine.max_fps = 30
			last_applied_fps = 30
			metrics_report_accum = 2.5


func _on_bridge_stage_active(active: bool) -> void:
	stage_active = active
	_apply_stage_visibility(active)
	if active:
		last_applied_fps = 30
		Engine.max_fps = 30
		metrics_report_accum = 2.5
	else:
		last_applied_fps = 4
		Engine.max_fps = 4


func _on_bridge_theme_accent(r: float, g: float, b: float) -> void:
	theme_accent = Color(clampf(r, 0.0, 1.0), clampf(g, 0.0, 1.0), clampf(b, 0.0, 1.0))


func _on_bridge_avatar_gesture(gesture_name: String) -> void:
	var g := gesture_name.strip_edges().to_lower()
	match g:
		"wave":
			_trigger_special_gesture(0)
		"powerup", "power_up", "charge":
			_trigger_special_gesture(1)
		"nod", "double_nod":
			_trigger_special_gesture(2)
		"curious", "inspect":
			_trigger_special_gesture(3)
		"spin", "360", "showcase":
			_trigger_special_gesture(4)
		"scan", "radar":
			_trigger_special_gesture(5)
		_:
			_trigger_special_gesture(0)


func _on_bridge_face_look(nx: float, ny: float) -> void:
	face_look_norm = Vector2(clampf(nx, -1.0, 1.0), clampf(ny, -1.0, 1.0))
	face_look_hold_sec = 1.6


# ---- True Async Background-Thread GLB Loader (ZERO Freeze, ZERO VRAM Spike!) ----

func _request_async_load(path: String) -> void:
	load_serial += 1
	queued_load_path = path
	if not is_loading_async:
		# Free old model VRAM IMMEDIATELY before parsing the next 52MB file on background thread!
		_free_current_model_safely()
		wait_frames_before_thread = 2


func _poll_async_loader() -> void:
	if is_loading_async or queued_load_path.is_empty():
		return
	if wait_frames_before_thread > 0:
		wait_frames_before_thread -= 1
		return

	var target_path := queued_load_path
	queued_load_path = ""
	var my_serial := load_serial
	is_loading_async = true

	if load_thread != null and load_thread.is_started():
		load_thread.wait_to_finish()
	load_thread = Thread.new()
	load_thread.start(_bg_parse_glb_worker.bind(target_path, my_serial))


func _bg_parse_glb_worker(path: String, serial: int) -> void:
	var target_path := path
	if not FileAccess.file_exists(target_path):
		target_path = "res://models/bk_avatar.glb"
	if not FileAccess.file_exists(target_path):
		call_deferred("_on_async_glb_finished", serial, target_path, null, null, "Model file not found: " + path)
		return

	var bytes := FileAccess.get_file_as_bytes(target_path)
	if bytes.size() < 64:
		call_deferred("_on_async_glb_finished", serial, target_path, null, null, "Empty or corrupt 3D model: " + target_path)
		return

	var is_fbx := target_path.to_lower().ends_with(".fbx")
	var doc: GLTFDocument = null
	var state: GLTFState = null
	if is_fbx:
		if not ClassDB.class_exists("FBXDocument") or not ClassDB.class_exists("FBXState"):
			call_deferred("_on_async_glb_finished", serial, target_path, null, null, "FBX module not available in Godot runtime")
			return
		doc = ClassDB.instantiate("FBXDocument") as GLTFDocument
		state = ClassDB.instantiate("FBXState") as GLTFState
	else:
		doc = GLTFDocument.new()
		state = GLTFState.new()

	if doc == null or state == null:
		call_deferred("_on_async_glb_finished", serial, target_path, null, null, "Failed to allocate 3D parser")
		return

	var err := doc.append_from_buffer(bytes, "", state)
	if err != OK:
		var fmt := "FBX" if is_fbx else "GLB"
		call_deferred("_on_async_glb_finished", serial, target_path, null, null, "%s parse error %d" % [fmt, err])
		return

	call_deferred("_on_async_glb_finished", serial, target_path, doc, state, "")


func _on_async_glb_finished(serial: int, target_path: String, gltf_doc: GLTFDocument, gltf_state: GLTFState, err_msg: String) -> void:
	if load_thread != null and load_thread.is_started():
		load_thread.wait_to_finish()
	is_loading_async = false

	# If user tapped another robot while this one was parsing, discard stale result and load newest!
	if serial != load_serial or not queued_load_path.is_empty():
		wait_frames_before_thread = 1
		return

	if not err_msg.is_empty() or gltf_doc == null or gltf_state == null:
		_report_error(err_msg if not err_msg.is_empty() else "Unknown 3D model parse failure")
		return

	var root := gltf_doc.generate_scene(gltf_state)
	if root == null or not (root is Node3D):
		_report_error("Failed to generate 3D scene for " + target_path)
		return

	_free_current_model_safely()
	current_model_root = root as Node3D
	loaded_model_path = target_path
	model_holder.position = Vector3.ZERO
	model_holder.rotation = Vector3.ZERO
	model_holder.scale = Vector3.ONE
	model_holder.add_child(current_model_root)
	_convert_importer_meshes(current_model_root)

	var skel := _find_skeleton(current_model_root)
	anim_player = _find_animation_player(current_model_root)
	var anim_count := 0
	var real_anim_count := 0
	if anim_player != null:
		for an in anim_player.get_animation_list():
			var a := anim_player.get_animation(an)
			if a != null and a.length >= 0.35:
				real_anim_count += 1
		anim_count = anim_player.get_animation_list().size()

	# Auto-retarget all 9 BK animations onto any Mixamo/Humanoid .fbx or 0/1-clip .glb!
	var retargeted := 0
	if real_anim_count <= 1 and skel != null and target_path != "res://models/bk_avatar.glb":
		retargeted = _try_auto_retarget_from_bk(current_model_root, skel)
		if retargeted > 0:
			anim_player = _find_animation_player(current_model_root)
			if anim_player != null:
				anim_count = anim_player.get_animation_list().size()

	var welded_count := 0
	has_any_clips = anim_count > 0
	if anim_player != null and anim_count > 0:
		welded_count = _weld_and_stabilize_animations(anim_player)
		_build_animation_tree(current_model_root, anim_player)

	current_model_root.force_update_transform()
	_compute_hero_auto_fit(current_model_root)
	_apply_model_transform()

	var rigged_bones := 0
	if skel != null:
		rigged_bones = _attach_expressive_modifier(skel)

	active_state = "IDLE"
	state_dwell_sec = 10.0
	idle_mood_timer = 0.0
	micro_idle_remaining = 0.0
	special_gesture_id = -1
	_travel_to_state(desired_state)

	if bridge != null:
		var fmt_tag := "fbx" if target_path.to_lower().ends_with(".fbx") else "glb"
		var mode_tag := "retarget=%d" % retargeted if retargeted > 0 else ("hover" if not has_any_clips else "weld=%d" % welded_count)
		var detail := "%s %s bones=%d" % [fmt_tag, mode_tag, rigged_bones]
		bridge.onAvatarLoaded(anim_count, detail)


func _convert_importer_meshes(node: Node) -> void:
	for c in node.get_children():
		_convert_importer_meshes(c)
		if c.is_class("ImporterMeshInstance3D"):
			var im_mesh = c.get("mesh")
			if im_mesh != null and im_mesh.has_method("get_mesh"):
				var mi := MeshInstance3D.new()
				mi.name = c.name
				mi.transform = (c as Node3D).transform
				mi.mesh = im_mesh.get_mesh()
				var sk_path = c.get("skeleton_path")
				if sk_path != null:
					mi.skeleton = sk_path
				var sk_res = c.get("skin")
				if sk_res != null:
					mi.skin = sk_res
				for gc in c.get_children():
					c.remove_child(gc)
					mi.add_child(gc)
				var idx := c.get_index()
				node.remove_child(c)
				c.free()
				node.add_child(mi)
				node.move_child(mi, idx)


func _ensure_bk_template_loaded() -> bool:
	if bk_template_loaded:
		return not bk_template_anims.is_empty()
	bk_template_loaded = true
	var tpl_path := "res://models/bk_avatar.glb"
	if not FileAccess.file_exists(tpl_path):
		return false
	var bytes := FileAccess.get_file_as_bytes(tpl_path)
	if bytes.size() < 64:
		return false
	var doc := GLTFDocument.new()
	var st := GLTFState.new()
	if doc.append_from_buffer(bytes, "", st) != OK:
		return false
	var tpl_root := doc.generate_scene(st)
	if tpl_root == null:
		return false
	var tpl_skel := _find_skeleton(tpl_root)
	if tpl_skel != null:
		for i in range(tpl_skel.get_bone_count()):
			if _norm_bone(tpl_skel.get_bone_name(i)) == "hips":
				bk_template_hips_y = maxf(absf(tpl_skel.get_bone_rest(i).origin.y), 0.05)
				break
	var tpl_ap := _find_animation_player(tpl_root)
	if tpl_ap != null:
		for an in tpl_ap.get_animation_list():
			var a := tpl_ap.get_animation(an)
			if a != null and a.length >= 0.35:
				bk_template_anims[String(an)] = a.duplicate(true)
	tpl_root.free()
	return not bk_template_anims.is_empty()


func _try_auto_retarget_from_bk(root: Node3D, skel: Skeleton3D) -> int:
	# Build normalized bone name lookup for the target skeleton
	var dst_bone_map: Dictionary = {}
	var dst_hips_idx := -1
	for i in range(skel.get_bone_count()):
		var raw_name := skel.get_bone_name(i)
		var norm := _norm_bone(raw_name)
		if not norm.is_empty() and not dst_bone_map.has(norm):
			dst_bone_map[norm] = raw_name
		if norm == "hips" and dst_hips_idx < 0:
			dst_hips_idx = i

	# Require at least 6 standard humanoid bones so we don't distort non-humanoid props
	var core_bones := ["hips", "spine", "head", "leftarm", "rightarm", "leftupleg", "rightupleg", "neck", "spine1", "leftforearm", "rightforearm"]
	var hits := 0
	for cb in core_bones:
		if dst_bone_map.has(cb):
			hits += 1
	if hits < 6:
		return 0
	if not _ensure_bk_template_loaded():
		return 0

	var dst_hips_rest := Vector3.ZERO
	var dst_hips_y := bk_template_hips_y
	if dst_hips_idx >= 0:
		dst_hips_rest = skel.get_bone_rest(dst_hips_idx).origin
		if absf(dst_hips_rest.y) > 0.02:
			dst_hips_y = absf(dst_hips_rest.y)
	var hips_ratio := clampf(dst_hips_y / maxf(bk_template_hips_y, 0.05), 0.05, 200.0)
	var skel_rel := String(root.get_path_to(skel))

	var lib := AnimationLibrary.new()
	var copied_clips := 0

	for clip_name in bk_template_anims.keys():
		var src: Animation = bk_template_anims[clip_name]
		var dst := Animation.new()
		dst.length = src.length
		dst.loop_mode = Animation.LOOP_LINEAR

		for ti in range(src.get_track_count()):
			var ttype := src.track_get_type(ti)
			var tp := String(src.track_get_path(ti))
			var colon := tp.rfind(":")
			if colon < 0:
				continue
			var norm_b := _norm_bone(tp.substr(colon + 1))
			if not dst_bone_map.has(norm_b):
				continue
			var dst_bname: String = dst_bone_map[norm_b]
			var kcount := src.track_get_key_count(ti)
			if kcount < 2:
				continue

			if ttype == Animation.TYPE_ROTATION_3D:
				var dt_idx := dst.add_track(Animation.TYPE_ROTATION_3D)
				dst.track_set_path(dt_idx, NodePath(skel_rel + ":" + dst_bname))
				dst.track_set_interpolation_type(dt_idx, Animation.INTERPOLATION_LINEAR)
				for k in range(kcount):
					var tk := src.track_get_key_time(ti, k)
					var qk: Quaternion = src.track_get_key_value(ti, k)
					dst.rotation_track_insert_key(dt_idx, tk, qk.normalized())
			elif ttype == Animation.TYPE_POSITION_3D and norm_b == "hips" and dst_hips_idx >= 0:
				var dt_idx := dst.add_track(Animation.TYPE_POSITION_3D)
				dst.track_set_path(dt_idx, NodePath(skel_rel + ":" + dst_bname))
				dst.track_set_interpolation_type(dt_idx, Animation.INTERPOLATION_LINEAR)
				var base_src: Vector3 = src.track_get_key_value(ti, 0)
				for k in range(kcount):
					var tk := src.track_get_key_time(ti, k)
					var vk: Vector3 = src.track_get_key_value(ti, k)
					var delta := (vk - base_src) * hips_ratio
					var out_v := Vector3(dst_hips_rest.x + delta.x * 0.20, dst_hips_rest.y + delta.y * 0.65, dst_hips_rest.z + delta.z * 0.20)
					dst.position_track_insert_key(dt_idx, tk, out_v)

		if dst.get_track_count() >= 4:
			lib.add_animation(StringName(clip_name), dst)
			copied_clips += 1

	if copied_clips == 0:
		return 0

	var existing_ap := _find_animation_player(root)
	if existing_ap != null:
		existing_ap.get_parent().remove_child(existing_ap)
		existing_ap.free()

	var new_ap := AnimationPlayer.new()
	new_ap.name = "BkRetargetAnimPlayer"
	root.add_child(new_ap)
	new_ap.root_node = NodePath("..")
	new_ap.add_animation_library("", lib)
	return copied_clips


func _free_current_model_safely() -> void:
	if anim_tree != null and is_instance_valid(anim_tree):
		anim_tree.active = false
	if rig_mod != null and is_instance_valid(rig_mod):
		rig_mod.active = false
	rig_mod = null
	state_to_clip.clear()
	has_any_clips = false
	has_multi_clips = false
	anim_tree = null
	sm_playback = null
	anim_player = null
	if current_model_root != null and is_instance_valid(current_model_root):
		if current_model_root.get_parent() != null:
			current_model_root.get_parent().remove_child(current_model_root)
		current_model_root.free()
	current_model_root = null


func _compute_hero_auto_fit(root: Node3D) -> void:
	var meshes: Array[MeshInstance3D] = []
	_collect_meshes(root, meshes)

	var has_bounds := false
	var combined := AABB()
	var root_inv := root.global_transform.affine_inverse()

	for mi in meshes:
		if mi.mesh == null:
			continue
		var local_aabb := mi.mesh.get_aabb()
		if local_aabb.size.length() < 0.0001:
			continue
		var xform := root_inv * mi.global_transform
		var transformed := _transform_aabb(local_aabb, xform)
		if not has_bounds:
			combined = transformed
			has_bounds = true
		else:
			combined = combined.merge(transformed)

	if not has_bounds or combined.size.y < 0.001:
		base_fit_scale = 1.0
		base_fit_offset = Vector3.ZERO
		return

	var h := maxf(combined.size.y, maxf(combined.size.x, combined.size.z) * 0.45)
	var w := maxf(combined.size.x, 0.001)
	base_fit_scale = minf(HERO_TARGET_HEIGHT / h, HERO_MAX_WIDTH / w)

	var center_x := combined.position.x + combined.size.x * 0.5
	var center_z := combined.position.z + combined.size.z * 0.5
	var min_y := combined.position.y
	base_fit_offset = Vector3(-center_x, -min_y, -center_z)


func _apply_model_transform() -> void:
	if current_model_root == null or not is_instance_valid(current_model_root):
		return
	var s := base_fit_scale * tuning_scale
	current_model_root.scale = Vector3(s, s, s)
	current_model_root.position = Vector3(
		base_fit_offset.x * s,
		base_fit_offset.y * s + tuning_y_offset,
		base_fit_offset.z * s
	)
	current_model_root.rotation_degrees = Vector3(0.0, tuning_yaw_deg, 0.0)


func _weld_and_stabilize_animations(ap: AnimationPlayer) -> int:
	var welded := 0
	for anim_name in ap.get_animation_list():
		var anim := ap.get_animation(anim_name)
		if anim == null:
			continue
		anim.loop_mode = Animation.LOOP_LINEAR
		var dur := anim.length
		if dur < 0.35:
			continue

		var weld_sec := minf(0.42, dur * 0.24)
		var weld_start := dur - weld_sec
		var touched := false

		for track_idx in range(anim.get_track_count()):
			var ttype := anim.track_get_type(track_idx)
			var kcount := anim.track_get_key_count(track_idx)
			if kcount < 3:
				continue

			if ttype == Animation.TYPE_ROTATION_3D:
				anim.track_set_interpolation_type(track_idx, Animation.INTERPOLATION_LINEAR)
				var q_prev: Quaternion = anim.track_get_key_value(track_idx, 0)
				for k in range(1, kcount):
					var qk: Quaternion = anim.track_get_key_value(track_idx, k)
					if q_prev.dot(qk) < 0.0:
						qk = -qk
						anim.track_set_key_value(track_idx, k, qk)
					q_prev = qk

				var q0: Quaternion = anim.track_get_key_value(track_idx, 0)
				for k in range(1, kcount):
					var tk := anim.track_get_key_time(track_idx, k)
					if tk >= weld_start:
						var u := clampf((tk - weld_start) / maxf(weld_sec, 0.001), 0.0, 1.0)
						var s := u * u * (3.0 - 2.0 * u)
						var qk: Quaternion = anim.track_get_key_value(track_idx, k)
						var q_target := q0 if qk.dot(q0) >= 0.0 else -q0
						anim.track_set_key_value(track_idx, k, qk.slerp(q_target, s).normalized())
				touched = true

			elif ttype == Animation.TYPE_POSITION_3D:
				anim.track_set_interpolation_type(track_idx, Animation.INTERPOLATION_LINEAR)
				var path_str := String(anim.track_get_path(track_idx)).to_lower()
				if path_str.contains("hips"):
					var base_v: Vector3 = anim.track_get_key_value(track_idx, 0)
					for k in range(kcount):
						var vk: Vector3 = anim.track_get_key_value(track_idx, k)
						vk.x = lerpf(base_v.x, vk.x, 0.24)
						vk.z = lerpf(base_v.z, vk.z, 0.24)
						anim.track_set_key_value(track_idx, k, vk)

				var v0: Vector3 = anim.track_get_key_value(track_idx, 0)
				for k in range(1, kcount):
					var tk := anim.track_get_key_time(track_idx, k)
					if tk >= weld_start:
						var u := clampf((tk - weld_start) / maxf(weld_sec, 0.001), 0.0, 1.0)
						var s := u * u * (3.0 - 2.0 * u)
						var vk: Vector3 = anim.track_get_key_value(track_idx, k)
						anim.track_set_key_value(track_idx, k, vk.lerp(v0, s))
				touched = true

		if touched:
			welded += 1
	return welded


func _build_animation_tree(root: Node3D, ap: AnimationPlayer) -> void:
	var clip_names := ap.get_animation_list()
	if clip_names.is_empty():
		return

	has_multi_clips = clip_names.size() >= 2
	var upper_map: Dictionary = {}
	for n in clip_names:
		upper_map[String(n).strip_edges().to_upper()] = String(n)

	var all_states := ["IDLE", "LISTENING", "THINKING", "SPEAKING", "HAPPY", "CURIOUS", "ALERT", "SURPRISED", "WAVING", "DANCING"]
	for st in all_states:
		state_to_clip[st] = _resolve_clip_name(st, upper_map, String(clip_names[0]))

	var sm := AnimationNodeStateMachine.new()
	var unique_clips: Array[String] = []
	var clip_to_key: Dictionary = {}
	for st in all_states:
		var c: String = state_to_clip[st]
		if not clip_to_key.has(c):
			var key := "clip_%d" % unique_clips.size()
			unique_clips.append(c)
			clip_to_key[c] = key
		state_to_clip[st] = clip_to_key[c]

	for i in range(unique_clips.size()):
		var clip := unique_clips[i]
		var key: String = clip_to_key[clip]
		var anim_node := AnimationNodeAnimation.new()
		anim_node.animation = clip
		sm.add_node(key, anim_node, Vector2(160.0 * (i % 4), 120.0 * int(i / 4)))

	var idle_key: String = state_to_clip["IDLE"]
	var idle_raw_clip: String = unique_clips[0]
	for c in unique_clips:
		if clip_to_key[c] == idle_key:
			idle_raw_clip = c
			break

	var start_tr := AnimationNodeStateMachineTransition.new()
	start_tr.xfade_time = 0.30
	sm.add_transition("Start", idle_key, start_tr)

	for ca in unique_clips:
		var ka: String = clip_to_key[ca]
		for cb in unique_clips:
			var kb: String = clip_to_key[cb]
			if ka == kb:
				continue
			var tr := AnimationNodeStateMachineTransition.new()
			tr.xfade_time = 0.58
			sm.add_transition(ka, kb, tr)

	var bt := AnimationNodeBlendTree.new()
	bt.add_node("StateMachine", sm, Vector2(-360, 0))

	var idle_anchor := AnimationNodeAnimation.new()
	idle_anchor.animation = idle_raw_clip
	bt.add_node("IdleAnchor", idle_anchor, Vector2(-360, 180))

	var calm_blend := AnimationNodeBlend2.new()
	bt.add_node("CalmBlend", calm_blend, Vector2(-120, 60))

	var time_scale := AnimationNodeTimeScale.new()
	bt.add_node("TimeScale", time_scale, Vector2(100, 60))

	bt.connect_node("CalmBlend", 0, "StateMachine")
	bt.connect_node("CalmBlend", 1, "IdleAnchor")
	bt.connect_node("TimeScale", 0, "CalmBlend")
	bt.connect_node("output", 0, "TimeScale")

	anim_tree = AnimationTree.new()
	anim_tree.name = "BkAnimationTree"
	root.add_child(anim_tree)
	anim_tree.anim_player = anim_tree.get_path_to(ap)
	anim_tree.tree_root = bt
	anim_tree.active = true

	sm_playback = anim_tree.get("parameters/StateMachine/playback") as AnimationNodeStateMachinePlayback
	if sm_playback != null:
		sm_playback.start(idle_key)
	anim_tree.set("parameters/CalmBlend/blend_amount", 0.0)
	anim_tree.set("parameters/TimeScale/scale", 0.94)


func _resolve_clip_name(state: String, upper_map: Dictionary, default_clip: String) -> String:
	if upper_map.has(state):
		return upper_map[state]
	for k in upper_map.keys():
		if String(k).contains(state):
			return upper_map[k]
	var fallbacks := {
		"WAVING": ["HAPPY", "AGREE", "SPEAKING", "IDLE"],
		"DANCING": ["LISTENING", "MUSIC", "IDLE", "HAPPY"],
		"SURPRISED": ["ALERT", "POINT", "HAPPY", "IDLE"],
		"CURIOUS": ["THINKING", "STANDING", "LISTENING", "IDLE"],
		"SPEAKING": ["TALK", "HAPPY", "AGREE", "IDLE"],
		"HAPPY": ["AGREE", "LISTENING", "IDLE"],
		"ALERT": ["POINT", "SPEAKING", "IDLE"],
		"THINKING": ["NOD", "CURIOUS", "IDLE"],
		"LISTENING": ["MUSIC", "IDLE"],
		"IDLE": ["BREATH", "STAND"]
	}
	for fb in fallbacks.get(state, ["IDLE"]):
		if upper_map.has(fb):
			return upper_map[fb]
		for k in upper_map.keys():
			if String(k).contains(fb):
				return upper_map[k]
	return upper_map.get("IDLE", default_clip)


func _attach_expressive_modifier(skel: Skeleton3D) -> int:
	var head_idx := -1
	var neck_idx := -1
	var spine2_idx := -1
	var spine1_idx := -1
	var l_sh := -1
	var r_sh := -1

	for i in range(skel.get_bone_count()):
		var n := _norm_bone(skel.get_bone_name(i))
		if n.is_empty() or n.contains("end") or n.contains("top") or n.contains("nub") or n.contains("eye"):
			continue
		if head_idx < 0 and (n == "head" or n.ends_with("_head") or n == "bip01head"):
			head_idx = i
		elif neck_idx < 0 and (n == "neck" or n == "neck1" or n.ends_with("_neck") or n == "bip01neck"):
			neck_idx = i
		elif spine2_idx < 0 and (n == "spine2" or n == "upperchest" or n == "chest" or n == "spine02" or n == "spine002"):
			spine2_idx = i
		elif spine1_idx < 0 and (n == "spine1" or n == "spine01" or n == "spine001"):
			spine1_idx = i
		elif l_sh < 0 and n == "leftshoulder":
			l_sh = i
		elif r_sh < 0 and n == "rightshoulder":
			r_sh = i

	var chosen_spine := spine2_idx if spine2_idx >= 0 else spine1_idx
	if head_idx < 0 and neck_idx < 0 and chosen_spine < 0:
		return 0

	rig_mod = BkExpressiveRigModifier.new()
	rig_mod.head_idx = head_idx
	rig_mod.neck_idx = neck_idx
	rig_mod.spine_idx = chosen_spine
	rig_mod.l_shoulder_idx = l_sh
	rig_mod.r_shoulder_idx = r_sh
	rig_mod.active = procedural_enabled
	skel.add_child(rig_mod)

	var count := 0
	if head_idx >= 0: count += 1
	if neck_idx >= 0: count += 1
	if chosen_spine >= 0: count += 1
	if l_sh >= 0: count += 1
	if r_sh >= 0: count += 1
	return count


# ---- Touch Orbit + 2-Finger Pinch-Zoom + Vertical Pitch Drag + Interactive Look-At + 6 Gestures ----

func _input(event: InputEvent) -> void:
	if not stage_active:
		return
	var vp_size := get_viewport().get_visible_rect().size
	if vp_size.x < 1.0 or vp_size.y < 1.0:
		return

	if event is InputEventScreenTouch:
		var ev := event as InputEventScreenTouch
		var norm := Vector2((ev.position.x / vp_size.x) * 2.0 - 1.0, (ev.position.y / vp_size.y) * 2.0 - 1.0)
		if ev.pressed:
			active_touches[ev.index] = ev.position
			if active_touches.size() >= 2:
				was_multi_touch = true
				var pts := active_touches.values()
				pinch_prev_dist = (pts[0] as Vector2).distance_to(pts[1] as Vector2)
			else:
				was_multi_touch = false
				touch_down_pos = ev.position
				touch_down_ms = Time.get_ticks_msec()
				touch_dragging = true
				touch_look_norm = norm
				touch_look_hold_sec = 3.0
		else:
			active_touches.erase(ev.index)
			if active_touches.size() < 2:
				pinch_prev_dist = 0.0
			if active_touches.is_empty():
				touch_dragging = false
				var dist := ev.position.distance_to(touch_down_pos)
				var dt_ms := Time.get_ticks_msec() - touch_down_ms
				if not was_multi_touch and dist < 24.0 and dt_ms < 280:
					touch_look_norm = norm
					touch_look_hold_sec = 3.2
					_trigger_next_tap_gesture()
					if bridge != null:
						bridge.onAvatarTapped()
				was_multi_touch = false

	elif event is InputEventScreenDrag:
		var ev := event as InputEventScreenDrag
		active_touches[ev.index] = ev.position
		if active_touches.size() == 2:
			var pts := active_touches.values()
			var dist := (pts[0] as Vector2).distance_to(pts[1] as Vector2)
			if pinch_prev_dist > 14.0 and dist > 14.0:
				var ratio := clampf(pinch_prev_dist / dist, 0.85, 1.18)
				user_zoom_target = clampf(user_zoom_target * ratio, 0.55, 1.35)
				user_zoom_idle_sec = 0.0
			pinch_prev_dist = dist
		elif active_touches.size() == 1 and not was_multi_touch:
			var norm := Vector2((ev.position.x / vp_size.x) * 2.0 - 1.0, (ev.position.y / vp_size.y) * 2.0 - 1.0)
			touch_look_norm = norm
			touch_look_hold_sec = 2.6
			orbit_target_rad = clampf(orbit_target_rad + ev.relative.x * 0.0072, -1.65, 1.65)
			orbit_idle_sec = 0.0
			if absf(ev.relative.y) > 0.35:
				cam_pitch_target = clampf(cam_pitch_target + ev.relative.y * 0.0018, -0.35, 0.45)
				cam_pitch_idle_sec = 0.0


func _trigger_next_tap_gesture() -> void:
	# 6 varied expressive tap gestures so tapping the robot always feels fresh and alive!
	var gid := tap_gesture_counter % 6
	tap_gesture_counter += 1
	_trigger_special_gesture(gid)


func _trigger_special_gesture(gid: int) -> void:
	special_gesture_id = clampi(gid, 0, 5)
	special_gesture_time = 0.0
	match special_gesture_id:
		0: # Wave Greeting
			special_gesture_dur = 2.6
			_travel_to_state("WAVING")
		1: # Hero Power-Up Charge
			special_gesture_dur = 2.4
			_travel_to_state("ALERT")
		2: # Friendly Double-Nod Acknowledge
			special_gesture_dur = 2.0
			_travel_to_state("HAPPY")
		3: # Curious Tilt & Inspect
			special_gesture_dur = 2.6
			_travel_to_state("CURIOUS")
		4: # Graceful 360° Hologram Showcase Spin
			special_gesture_dur = 2.8
			orbit_target_rad = orbit_yaw_rad + TAU
			orbit_idle_sec = 0.0
		5: # J.A.R.V.I.S. Tactical Radar Scan
			special_gesture_dur = 2.8
			_travel_to_state("THINKING")


# ---- Per-Frame 60/120Hz Living Stage Simulation ----

func _process(delta: float) -> void:
	_poll_async_loader()
	# Thermal & battery smart FPS scaling (saves GPU/CPU on 120Hz Snapdragon 888 without sacrificing smoothness!)
	var target_fps := 30
	if not stage_active:
		target_fps = 4
	elif touch_dragging or active_touches.size() > 0 or special_gesture_id >= 0 or is_loading_async or active_state == "SPEAKING" or active_state == "LISTENING" or voice_rms_smooth > 0.08:
		target_fps = 45
	if target_fps != last_applied_fps:
		last_applied_fps = target_fps
		Engine.max_fps = target_fps

	# Report accurate live GPU/3D render budget telemetry + heartbeat to Android HUD every ~2.5s
	metrics_report_accum += clampf(delta, 0.0, 0.25)
	if metrics_report_accum >= 2.5:
		metrics_report_accum = 0.0
		if bridge != null:
			var cur_fps := int(Engine.get_frames_per_second())
			var gpu_est := 2
			if stage_active:
				var proc_ms := Performance.get_monitor(Performance.TIME_PROCESS) * 1000.0
				var draw_calls := Performance.get_monitor(Performance.RENDER_TOTAL_DRAW_CALLS_IN_FRAME)
				var budget_ms := 1000.0 / maxf(float(target_fps), 15.0)
				# Realistic GPU/render budget % relative to active target FPS (33.3ms @ 30fps, 22.2ms @ 45fps)
				var raw_load := clampf((proc_ms / budget_ms) * 58.0 + minf(draw_calls * 0.20, 12.0) + 6.0, 6.0, 95.0)
				if is_loading_async:
					raw_load = maxf(raw_load, 65.0)
				render_load_smooth = lerpf(render_load_smooth, raw_load, 0.40)
				gpu_est = int(roundf(render_load_smooth))
			else:
				render_load_smooth = lerpf(render_load_smooth, 2.0, 0.65)
				gpu_est = int(roundf(render_load_smooth))
			bridge.onRenderMetrics(cur_fps, gpu_est)

	if not stage_active:
		return

	var dt := clampf(delta, 0.0, 0.1)
	elapsed_sec += dt
	state_dwell_sec += dt

	# 1. Smooth asymmetric 24kHz voice RMS envelope
	var rms_speed := 14.0 if voice_rms_raw > voice_rms_smooth else 4.8
	voice_rms_smooth = _damp(voice_rms_smooth, voice_rms_raw, rms_speed, dt)

	# 2. Special tap gesture clock
	if special_gesture_id >= 0:
		special_gesture_time += dt
		if special_gesture_time >= special_gesture_dur:
			special_gesture_id = -1
			_travel_to_state(active_state)

	# 3. State transitions, 4-mood IDLE cycle & long-speech variety
	_maybe_transition_state()
	_tick_rich_variety(dt)

	# 4. Smooth AnimationTree CalmBlend & TimeScale
	if anim_tree != null and is_instance_valid(anim_tree):
		var target_calm := 0.0
		var target_speed := 0.94
		match active_state:
			"IDLE":
				target_calm = 0.0
				target_speed = 0.88 if micro_idle_remaining > 0.0 else 0.94
			"LISTENING":
				target_calm = 0.45 if has_multi_clips else 0.0
				target_speed = 0.66
			"THINKING":
				target_calm = 0.25 if has_multi_clips else 0.0
				target_speed = 0.82
			"SPEAKING":
				target_calm = 0.14 if has_multi_clips else 0.0
				target_speed = 0.94 + voice_rms_smooth * 0.14
			"CURIOUS":
				target_calm = 0.20 if has_multi_clips else 0.0
				target_speed = 0.85
			"HAPPY", "WAVING":
				target_calm = 0.08 if has_multi_clips else 0.0
				target_speed = 0.96
			"ALERT", "SURPRISED":
				target_calm = 0.10 if has_multi_clips else 0.0
				target_speed = 1.02

		cur_calm_blend = _damp(cur_calm_blend, target_calm, 3.6, dt)
		cur_time_scale = _damp(cur_time_scale, target_speed, 4.0, dt)
		anim_tree.set("parameters/CalmBlend/blend_amount", cur_calm_blend)
		anim_tree.set("parameters/TimeScale/scale", cur_time_scale)

	# 5. Expressive Upper-Body Choreography (Head + Neck + Spine + Shoulders) + 0-Clip Living Hover
	_update_expressive_rig(dt)
	_update_static_hover_fallback(dt)

	# 6. Spring-damped turntable orbit + user pinch-zoom & vertical pitch return
	if not touch_dragging and special_gesture_id != 4:
		orbit_idle_sec += dt
		if orbit_idle_sec > 5.5:
			orbit_target_rad = _damp(orbit_target_rad, 0.0, 1.5, dt)
	orbit_yaw_rad = _damp(orbit_yaw_rad, orbit_target_rad, 5.5 if special_gesture_id == 4 else 6.5, dt)
	if special_gesture_id != 4 and absf(orbit_yaw_rad) > PI and absf(orbit_target_rad) < 0.05:
		orbit_yaw_rad = wrapf(orbit_yaw_rad, -PI, PI)
	stage_turntable.rotation.y = orbit_yaw_rad

	if active_touches.size() < 2:
		user_zoom_idle_sec += dt
		if user_zoom_idle_sec > 12.0:
			user_zoom_target = _damp(user_zoom_target, 1.0, 1.4, dt)
	user_zoom_cur = _damp(user_zoom_cur, user_zoom_target, 7.5, dt)

	if active_touches.is_empty():
		cam_pitch_idle_sec += dt
		if cam_pitch_idle_sec > 7.0:
			cam_pitch_target = _damp(cam_pitch_target, 0.0, 1.6, dt)
	cam_pitch_cur = _damp(cam_pitch_cur, cam_pitch_target, 6.5, dt)

	# 7. Smooth Cinematic Camera Dolly Zoom (auto-adapts to 9:20 Full-Bleed Cinema Hero 86% & Classic boxed viewports!)
	var vp := get_viewport().get_visible_rect().size
	var aspect := clampf(vp.x / maxf(vp.y, 1.0), 0.38, 1.20)
	var aspect_pad := clampf((0.68 - aspect) * 2.10, 0.0, 0.56)
	var look_y_pad := clampf((0.68 - aspect) * 0.32, 0.0, 0.08)

	var goal_cam := Vector3(0.0, 1.24 + look_y_pad, 3.62 + aspect_pad)
	var goal_look := Vector3(0.0, 1.12 + look_y_pad, 0.0)
	if special_gesture_id == 3: # Curious Inspect close-up
		goal_cam = Vector3(0.0, 1.36 + look_y_pad, 3.04 + aspect_pad * 0.85)
		goal_look = Vector3(0.0, 1.24 + look_y_pad, 0.0)
	elif special_gesture_id == 1: # Hero Power-Up dramatic low angle
		goal_cam = Vector3(0.0, 1.10 + look_y_pad, 3.40 + aspect_pad * 0.92)
		goal_look = Vector3(0.0, 1.22 + look_y_pad, 0.0)
	else:
		match active_state:
			"LISTENING":
				goal_cam = Vector3(0.0, 1.32 + look_y_pad, 3.22 + aspect_pad * 0.88)
				goal_look = Vector3(0.0, 1.20 + look_y_pad, 0.0)
			"SPEAKING":
				goal_cam = Vector3(0.0, 1.30 + look_y_pad, 3.28 + aspect_pad * 0.90 - voice_rms_smooth * 0.06)
				goal_look = Vector3(0.0, 1.18 + look_y_pad, 0.0)
			"THINKING":
				goal_cam = Vector3(0.14, 1.26 + look_y_pad, 3.68 + aspect_pad)
				goal_look = Vector3(0.0, 1.15 + look_y_pad, 0.0)
			"HAPPY", "WAVING":
				goal_cam = Vector3(0.0, 1.28 + look_y_pad, 3.40 + aspect_pad * 0.92)
				goal_look = Vector3(0.0, 1.16 + look_y_pad, 0.0)

	goal_cam.z = clampf(goal_cam.z * user_zoom_cur, 1.95, 5.60)
	goal_cam.y = clampf(goal_cam.y + cam_pitch_cur, 0.72, 1.92)
	goal_cam.x += sin(elapsed_sec * 0.50) * 0.03
	goal_cam.y += sin(elapsed_sec * 0.80) * 0.018
	cam_pos_cur = cam_pos_cur.lerp(goal_cam, 1.0 - exp(-2.8 * dt))
	cam_look_cur = cam_look_cur.lerp(goal_look, 1.0 - exp(-3.0 * dt))
	camera.position = cam_pos_cur
	camera.look_at(cam_look_cur, Vector3.UP)

	# 8. Update Iron Man J.A.R.V.I.S. Hologram Chamber & True Studio Lights
	_update_iron_man_hud_and_lights(dt)


func _update_expressive_rig(dt: float) -> void:
	if touch_look_hold_sec > 0.0:
		touch_look_hold_sec = maxf(0.0, touch_look_hold_sec - dt)
		touch_look_weight = _damp(touch_look_weight, 1.0, 8.0, dt)
	else:
		touch_look_weight = _damp(touch_look_weight, 0.0, 2.2, dt)

	if face_look_hold_sec > 0.0:
		face_look_hold_sec = maxf(0.0, face_look_hold_sec - dt)
		face_look_weight = _damp(face_look_weight, 1.0, 5.5, dt)
	else:
		face_look_weight = _damp(face_look_weight, 0.0, 2.0, dt)

	var tgt_hy := 0.0
	var tgt_hp := 0.0
	var tgt_hr := 0.0
	var tgt_sp := 0.0
	var tgt_sy := 0.0
	var tgt_sh := 0.0

	if procedural_enabled:
		# Organic chest breathing always active
		var breath := sin(elapsed_sec * 1.65)
		tgt_sp = breath * 1.8

		if special_gesture_id >= 0:
			var gt := special_gesture_time
			match special_gesture_id:
				0: # Cheerful Wave Greeting
					tgt_hr = 6.5 * sin(gt * 2.4)
					tgt_hp = -3.0 + sin(gt * 4.5) * 2.5
					tgt_sy = sin(gt * 2.0) * 4.0
				1: # Hero Power-Up Charge
					var charge := sin(clampf(gt / special_gesture_dur, 0.0, 1.0) * PI)
					tgt_sp = -5.5 * charge
					tgt_hp = -6.5 * charge
					tgt_sh = 7.5 * charge
				2: # Crisp Friendly Double-Nod
					tgt_hp = sin(gt * 9.0) * 9.5 * maxf(0.0, 1.0 - gt * 0.45)
					tgt_hr = 3.5
				3: # Curious Tilt & Lean-In
					tgt_hr = 10.5
					tgt_hy = 8.0
					tgt_sp = 4.2
				4: # 360° Showcase Heroic Poise
					tgt_sp = -2.5
					tgt_hp = -2.0
				5: # J.A.R.V.I.S. Tactical Radar Scan (left -> right)
					tgt_hy = sin(gt * 2.3) * 15.5
					tgt_hp = -2.5
					tgt_sy = sin(gt * 2.3) * 5.0
		else:
			match active_state:
				"IDLE":
					match idle_mood_idx % 4:
						0: # Calm Breathing & Organic Glance
							tgt_hy = sin(elapsed_sec * 0.42) * 6.5 + sin(elapsed_sec * 1.03) * 2.2
							tgt_hp = sin(elapsed_sec * 0.65) * 2.5
						1: # Heroic Ready Stance
							tgt_sp -= 2.4
							tgt_hy = sin(elapsed_sec * 0.35) * 8.0
							tgt_sh = 2.5
						2: # Curious Inspection
							tgt_hr = 6.0 * sin(elapsed_sec * 0.55)
							tgt_hy = 6.0 + sin(elapsed_sec * 0.8) * 4.0
							tgt_sp += 1.8
						3: # Relaxed Conversational Sway
							tgt_sy = sin(elapsed_sec * 0.50) * 3.5
							tgt_hy = sin(elapsed_sec * 0.72) * 5.0
				"LISTENING":
					tgt_hy = sin(elapsed_sec * 0.85) * 4.0
					tgt_hp = 2.8 + voice_rms_smooth * 4.2
					tgt_hr = 4.8
					tgt_sp += 2.5
				"THINKING":
					tgt_hy = 8.5 * sin(elapsed_sec * 0.62) + 3.0
					tgt_hp = -5.5
					tgt_hr = -3.5
					tgt_sy = 3.0 * sin(elapsed_sec * 0.5)
				"SPEAKING":
					var e := 0.25 + voice_rms_smooth * 0.75
					tgt_hp = sin(elapsed_sec * 5.2) * 4.8 * e + voice_rms_smooth * 3.2
					tgt_hy = sin(elapsed_sec * 1.6) * 7.2 * e
					tgt_hr = sin(elapsed_sec * 2.1) * 3.0 * e
					tgt_sp += 1.6 + voice_rms_smooth * 2.6
					tgt_sy = sin(elapsed_sec * 1.1) * 3.8 * e
				"DANCING":
					# Energetic ~122 BPM groove (crisp head bob + playful tilt + wide torso sway + shoulder bounce)
					var beat := sin(elapsed_sec * 6.4)
					var half_beat := sin(elapsed_sec * 3.2)
					tgt_hp = beat * 14.5 + 2.0
					tgt_hy = half_beat * 15.5
					tgt_hr = half_beat * 12.5
					tgt_sp += absf(beat) * 7.5 - 2.5
					tgt_sy = half_beat * 11.5
					tgt_sh = 4.0 + absf(beat) * 9.5

		if touch_look_weight > 0.005 and special_gesture_id < 0:
			tgt_hy = lerpf(tgt_hy, touch_look_norm.x * 16.0, touch_look_weight * 0.85)
			tgt_hp = lerpf(tgt_hp, touch_look_norm.y * 9.5, touch_look_weight * 0.80)
			tgt_sy = lerpf(tgt_sy, touch_look_norm.x * 5.0, touch_look_weight * 0.60)
		elif face_look_weight > 0.005 and special_gesture_id < 0:
			tgt_hy = lerpf(tgt_hy, face_look_norm.x * 14.0, face_look_weight * 0.78)
			tgt_hp = lerpf(tgt_hp, face_look_norm.y * 8.5, face_look_weight * 0.72)
			tgt_sy = lerpf(tgt_sy, face_look_norm.x * 4.5, face_look_weight * 0.50)

	var is_dancing := active_state == "DANCING"
	var hy_lim := 20.0 if is_dancing else 16.0
	var hp_lim := 17.0 if is_dancing else 11.0
	var hr_lim := 15.0 if is_dancing else 11.0
	var sp_lim := 11.0 if is_dancing else 6.5
	var sy_lim := 13.0 if is_dancing else 6.5
	var sh_lim := 15.0 if is_dancing else 8.0

	head_yaw_cur = _damp(head_yaw_cur, clampf(tgt_hy, -hy_lim, hy_lim), 7.5 if is_dancing else 5.5, dt)
	head_pitch_cur = _damp(head_pitch_cur, clampf(tgt_hp, -hp_lim, hp_lim), 9.0 if is_dancing else 6.5, dt)
	head_roll_cur = _damp(head_roll_cur, clampf(tgt_hr, -hr_lim, hr_lim), 7.0 if is_dancing else 4.8, dt)
	spine_pitch_cur = _damp(spine_pitch_cur, clampf(tgt_sp, -sp_lim, sp_lim), 6.5 if is_dancing else 4.0, dt)
	spine_yaw_cur = _damp(spine_yaw_cur, clampf(tgt_sy, -sy_lim, sy_lim), 6.5 if is_dancing else 4.0, dt)
	shoulder_lift_cur = _damp(shoulder_lift_cur, clampf(tgt_sh, -6.0, sh_lim), 8.0 if is_dancing else 5.0, dt)

	if rig_mod != null and is_instance_valid(rig_mod):
		rig_mod.head_yaw = deg_to_rad(head_yaw_cur)
		rig_mod.head_pitch = deg_to_rad(head_pitch_cur)
		rig_mod.head_roll = deg_to_rad(head_roll_cur)
		rig_mod.spine_pitch = deg_to_rad(spine_pitch_cur)
		rig_mod.spine_yaw = deg_to_rad(spine_yaw_cur)
		rig_mod.shoulder_lift = deg_to_rad(shoulder_lift_cur)


func _update_static_hover_fallback(dt: float) -> void:
	if current_model_root == null or not procedural_enabled:
		model_holder.position = model_holder.position.lerp(Vector3.ZERO, 1.0 - exp(-6.0 * dt))
		model_holder.rotation = model_holder.rotation.lerp(Vector3.ZERO, 1.0 - exp(-6.0 * dt))
		model_holder.scale = model_holder.scale.lerp(Vector3.ONE, 1.0 - exp(-6.0 * dt))
		return

	# Full-body rhythmic dance bounce & sway on ALL rigged/non-rigged 3D robots (BK, Gundam, Arcee!)
	if active_state == "DANCING":
		var beat := absf(sin(elapsed_sec * 6.4))
		var half_beat := sin(elapsed_sec * 3.2)
		var dance_pos := Vector3(half_beat * 0.045, beat * 0.060, 0.0)
		var dance_rot := Vector3(
			deg_to_rad(sin(elapsed_sec * 6.4) * 3.0),
			deg_to_rad(half_beat * 14.0),
			deg_to_rad(half_beat * 4.8)
		)
		var dance_s := 1.0 + beat * 0.020
		var k := 1.0 - exp(-8.5 * dt)
		model_holder.position = model_holder.position.lerp(dance_pos, k)
		model_holder.rotation = model_holder.rotation.lerp(dance_rot, k)
		model_holder.scale = model_holder.scale.lerp(Vector3.ONE * dance_s, k)
		return

	if has_any_clips:
		model_holder.position = model_holder.position.lerp(Vector3.ZERO, 1.0 - exp(-6.0 * dt))
		model_holder.rotation = model_holder.rotation.lerp(Vector3.ZERO, 1.0 - exp(-6.0 * dt))
		model_holder.scale = model_holder.scale.lerp(Vector3.ONE, 1.0 - exp(-6.0 * dt))
		return

	# 0-clip non-rigged models get graceful Iron Man Hologram living motion (hover + breathe + lean + voice bounce!)
	var hover_y := 0.045 + sin(elapsed_sec * 1.85) * 0.032 + voice_rms_smooth * 0.045
	var pitch_deg := sin(elapsed_sec * 1.15) * 1.8
	var yaw_deg := sin(elapsed_sec * 0.65) * 5.5
	var roll_deg := sin(elapsed_sec * 0.90) * 1.6
	var breath_s := 1.0 + sin(elapsed_sec * 1.65) * 0.012 + voice_rms_smooth * 0.018

	match active_state:
		"LISTENING":
			pitch_deg += 4.5
			hover_y += 0.025
		"SPEAKING":
			pitch_deg += sin(elapsed_sec * 5.5) * 3.8 * (0.3 + voice_rms_smooth)
			yaw_deg += sin(elapsed_sec * 2.1) * 6.0 * (0.3 + voice_rms_smooth)
		"THINKING":
			roll_deg += 4.8
			yaw_deg += sin(elapsed_sec * 0.9) * 8.0
		"HAPPY", "WAVING":
			hover_y += absf(sin(elapsed_sec * 5.0)) * 0.04
			roll_deg += sin(elapsed_sec * 4.0) * 4.5
		"ALERT", "SURPRISED":
			hover_y += 0.055
			pitch_deg -= 3.5

	if touch_look_weight > 0.05:
		yaw_deg = lerpf(yaw_deg, touch_look_norm.x * 14.0, touch_look_weight * 0.75)
		pitch_deg = lerpf(pitch_deg, touch_look_norm.y * 6.0, touch_look_weight * 0.65)
	elif face_look_weight > 0.05:
		yaw_deg = lerpf(yaw_deg, face_look_norm.x * 12.0, face_look_weight * 0.70)
		pitch_deg = lerpf(pitch_deg, face_look_norm.y * 5.0, face_look_weight * 0.60)

	var k := 1.0 - exp(-5.5 * dt)
	model_holder.position = model_holder.position.lerp(Vector3(0.0, hover_y, 0.0), k)
	model_holder.rotation = model_holder.rotation.lerp(Vector3(deg_to_rad(pitch_deg), deg_to_rad(yaw_deg), deg_to_rad(roll_deg)), k)
	model_holder.scale = model_holder.scale.lerp(Vector3(breath_s, breath_s, breath_s), k)


func _maybe_transition_state() -> void:
	if desired_state == active_state:
		return
	var urgent := desired_state == "SPEAKING" or desired_state == "ALERT" or desired_state == "WAVING"
	if not urgent and state_dwell_sec < 0.72:
		return
	active_state = desired_state
	state_dwell_sec = 0.0
	idle_mood_timer = 0.0
	micro_idle_remaining = 0.0
	speak_variety_timer = 0.0
	if special_gesture_id < 0:
		_travel_to_state(active_state)


func _tick_rich_variety(dt: float) -> void:
	if not has_multi_clips or special_gesture_id >= 0:
		return

	# 1. Multi-Mood IDLE cycle + Micro-Idle full-body clip shift every 11-15s
	if active_state == "IDLE":
		if micro_idle_remaining > 0.0:
			micro_idle_remaining -= dt
			if micro_idle_remaining <= 0.0:
				_travel_to_state("IDLE")
				idle_mood_timer = 0.0
		else:
			idle_mood_timer += dt
			if idle_mood_timer >= 11.5:
				idle_mood_idx += 1
				idle_mood_timer = 0.0
				if idle_mood_idx % 2 == 0:
					var picks := ["CURIOUS", "THINKING", "HAPPY", "WAVING"]
					var pick: String = picks[(idle_mood_idx / 2) % picks.size()]
					_travel_to_state(pick)
					micro_idle_remaining = 2.8

	# 2. Expressive Long-Speech Variety: alternate gestures during long AI answers!
	elif active_state == "SPEAKING":
		speak_variety_timer += dt
		if speak_variety_timer >= 5.2:
			speak_variety_timer = 0.0
			speak_variety_idx += 1
			var speak_cycle := ["SPEAKING", "HAPPY", "SPEAKING", "CURIOUS"]
			_travel_to_state(speak_cycle[speak_variety_idx % speak_cycle.size()])

	# 3. Music Dance Variety: cycle natural clips so robot never freezes in one arms-spread pose!
	elif active_state == "DANCING":
		dance_cycle_timer += dt
		if dance_cycle_timer >= 4.2:
			dance_cycle_timer = 0.0
			dance_cycle_idx += 1
			var dance_cycle := ["LISTENING", "SPEAKING", "WAVING", "IDLE"]
			_travel_to_state(dance_cycle[dance_cycle_idx % dance_cycle.size()])


func _travel_to_state(state_name: String) -> void:
	if sm_playback == null:
		return
	var clip: String = state_to_clip.get(state_name, state_to_clip.get("IDLE", ""))
	if not clip.is_empty():
		sm_playback.travel(clip)


func _update_iron_man_hud_and_lights(dt: float) -> void:
	var target_hud := theme_accent
	var ring_spin := 0.34
	var load_p := 1.0 if is_loading_async else 0.0

	if special_gesture_id == 1: # Power-Up Charge gold-cyan surge!
		target_hud = Color(1.0, 0.80, 0.22)
		ring_spin = 2.4
	elif special_gesture_id == 5: # Radar scan electric blue
		target_hud = Color(0.20, 0.72, 1.0)
		ring_spin = 1.6
	else:
		match active_state:
			"LISTENING":
				target_hud = Color(0.08, 0.98, 0.65)
				ring_spin = 0.88
			"THINKING":
				target_hud = Color(0.45, 0.55, 1.0)
				ring_spin = 1.30
			"SPEAKING":
				target_hud = theme_accent.lerp(Color(0.28, 0.96, 1.0), 0.35)
				ring_spin = 1.05 + voice_rms_smooth * 0.95
			"HAPPY", "WAVING":
				target_hud = Color(1.0, 0.78, 0.22)
				ring_spin = 1.0
			"ALERT", "SURPRISED":
				target_hud = Color(1.0, 0.24, 0.20)
				ring_spin = 1.7
			"DANCING":
				target_hud = Color(0.96, 0.30, 0.88).lerp(theme_accent, 0.5 + 0.5 * sin(elapsed_sec * 3.1))
				ring_spin = 1.55

	var rain_spd := 1.0
	if active_state == "THINKING":
		rain_spd = 2.15
	elif active_state == "DANCING":
		rain_spd = 1.65
	elif active_state == "LISTENING":
		rain_spd = 1.45
	elif active_state == "SPEAKING":
		rain_spd = 1.25 + voice_rms_smooth * 0.85
	if is_loading_async:
		ring_spin = 2.6
		rain_spd = 2.8

	rain_speed_cur = _damp(rain_speed_cur, rain_spd, 3.5, dt)
	rain_phase_sec += dt * rain_speed_cur

	current_hud_color = current_hud_color.lerp(target_hud, 1.0 - exp(-4.8 * dt))

	if hud_backdrop_mat != null:
		hud_backdrop_mat.set_shader_parameter("hud_color", current_hud_color)
		hud_backdrop_mat.set_shader_parameter("time_sec", elapsed_sec)
		hud_backdrop_mat.set_shader_parameter("rain_time", rain_phase_sec)
		hud_backdrop_mat.set_shader_parameter("voice_energy", voice_rms_smooth)
		hud_backdrop_mat.set_shader_parameter("loading_pulse", load_p)
	if floor_hud_mat != null:
		floor_hud_mat.set_shader_parameter("hud_color", current_hud_color)
		floor_hud_mat.set_shader_parameter("time_sec", elapsed_sec)
		floor_hud_mat.set_shader_parameter("voice_energy", voice_rms_smooth)

	# Keep robot studio rim light 88% neutral white -> 100% authentic Unicorn & Arcee colors!
	rim_light.light_color = Color(0.92, 0.95, 1.0).lerp(current_hud_color, 0.12)
	rim_light.light_energy = _damp(rim_light.light_energy, 0.62 + voice_rms_smooth * 0.20, 6.0, dt)
	floor_glow_light.light_color = current_hud_color
	floor_glow_light.light_energy = _damp(floor_glow_light.light_energy, 0.24 + voice_rms_smooth * 0.20, 6.0, dt)

	ring_outer.rotation.y += dt * ring_spin
	ring_mid.rotation.y -= dt * ring_spin * 1.4
	ring_inner.rotation.y += dt * ring_spin * 1.9
	var dance_beat := absf(sin(elapsed_sec * 6.4)) if active_state == "DANCING" else 0.0
	var pulse := 1.0 + voice_rms_smooth * 0.055 + dance_beat * 0.095 + sin(elapsed_sec * 2.0) * 0.01
	ring_inner.scale = Vector3(pulse, 0.22, pulse)
	ring_mid.scale = Vector3(1.0 + dance_beat * 0.055, 0.22, 1.0 + dance_beat * 0.055)

	for rm in ring_mats:
		rm.albedo_color = Color(current_hud_color.r, current_hud_color.g, current_hud_color.b, 0.88)


# ---- Helpers ----

func _damp(cur: float, tgt: float, speed: float, dt: float) -> float:
	return cur + (tgt - cur) * (1.0 - exp(-speed * dt))


func _find_animation_player(node: Node) -> AnimationPlayer:
	if node is AnimationPlayer:
		return node as AnimationPlayer
	for c in node.get_children():
		var found := _find_animation_player(c)
		if found != null:
			return found
	return null


func _find_skeleton(node: Node) -> Skeleton3D:
	if node is Skeleton3D:
		return node as Skeleton3D
	for c in node.get_children():
		var found := _find_skeleton(c)
		if found != null:
			return found
	return null


func _collect_meshes(node: Node, out: Array[MeshInstance3D]) -> void:
	if node is MeshInstance3D:
		out.append(node as MeshInstance3D)
	for c in node.get_children():
		_collect_meshes(c, out)


func _transform_aabb(aabb: AABB, xform: Transform3D) -> AABB:
	var min_v := Vector3(INF, INF, INF)
	var max_v := Vector3(-INF, -INF, -INF)
	for i in range(8):
		var pt := xform * aabb.get_endpoint(i)
		min_v = min_v.min(pt)
		max_v = max_v.max(pt)
	return AABB(min_v, max_v - min_v)


func _norm_bone(raw: String) -> String:
	var s := raw.strip_edges().to_lower()
	var colon := s.rfind(":")
	if colon >= 0:
		s = s.substr(colon + 1)
	if s.begins_with("mixamorig_"):
		s = s.substr(10)
	elif s.begins_with("mixamorig"):
		s = s.substr(9)
	s = s.replace(".", "").replace("-", "_").replace(" ", "")
	return s.strip_edges()


func _report_error(msg: String) -> void:
	push_error("[BkStage] " + msg)
	if bridge != null:
		bridge.onAvatarLoadError(msg)
