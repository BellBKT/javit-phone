extends Node3D

## BK v2.0.2 — Godot 4.4 Iron Man J.A.R.V.I.S. 3D Robot Stage
## Fixes & Upgrades:
## 1. Anti-Crash Deferred 2-Phase GLB Swapper: frees old 52MB VRAM cleanly 1 frame before loading next model -> ZERO SIGSEGV!
## 2. True Studio PBR + Sky IBL Lighting + High-Threshold Bloom (1.45): Gundam Unicorn white/gold & Hulkbuster red/gold stay 100% true color!
## 3. Iron Man J.A.R.V.I.S. Holographic 3D Chamber: custom GLSL hex-grid + rotating segmented HUD rings + radar sweep + Arc Reactor floor!
## 4. Silky Zero-Jerk Animations: Quaternion continuity sign-fix + SLERP (INTERPOLATION_LINEAR) + 0.42s seamless loop weld + Hips stabilization!
## 5. Native SkeletonModifier3D Head/Neck gentle Touch Look-At & voice nods (zero LookAtModifier3D tween stutter!).

const HERO_TARGET_HEIGHT: float = 2.12
const HERO_MAX_WIDTH: float = 1.50

# Inner SkeletonModifier3D: applies silky clamped Head/Neck look-at & speech nods right AFTER AnimationTree!
class BkGentleLookModifier extends SkeletonModifier3D:
	var head_idx: int = -1
	var neck_idx: int = -1
	var yaw_rad: float = 0.0
	var pitch_rad: float = 0.0
	var roll_rad: float = 0.0

	func _process_modification() -> void:
		var skel := get_skeleton()
		if skel == null:
			return
		if absf(yaw_rad) < 0.002 and absf(pitch_rad) < 0.002 and absf(roll_rad) < 0.002:
			return
		if neck_idx >= 0:
			var q_neck := Quaternion.from_euler(Vector3(pitch_rad * 0.35, yaw_rad * 0.35, roll_rad * 0.30))
			var base_n := skel.get_bone_pose_rotation(neck_idx)
			skel.set_bone_pose_rotation(neck_idx, (base_n * q_neck).normalized())
		if head_idx >= 0:
			var q_head := Quaternion.from_euler(Vector3(pitch_rad * 0.65, yaw_rad * 0.65, roll_rad * 0.70))
			var base_h := skel.get_bone_pose_rotation(head_idx)
			skel.set_bone_pose_rotation(head_idx, (base_h * q_head).normalized())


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

# Iron Man J.A.R.V.I.S. Hologram HUD & Pedestal
var hud_backdrop_mat: ShaderMaterial
var floor_hud_mat: ShaderMaterial
var ring_outer: MeshInstance3D
var ring_mid: MeshInstance3D
var ring_inner: MeshInstance3D
var ring_mats: Array[StandardMaterial3D] = []
var particles: GPUParticles3D
var particle_mat: StandardMaterial3D

# Loaded avatar runtime handles
var current_model_root: Node3D = null
var anim_player: AnimationPlayer = null
var anim_tree: AnimationTree = null
var sm_playback: AnimationNodeStateMachinePlayback = null
var state_to_clip: Dictionary = {}
var has_multi_clips: bool = false
var look_mod: BkGentleLookModifier = null

# Deferred safe 2-phase GLB swapper (prevents GLThread SIGSEGV / VRAM spikes on 52MB models)
var pending_load_path: String = ""
var pending_load_phase: int = 0
var loaded_model_path: String = ""

# Tuning & bridge parameters
var tuning_scale: float = 1.0
var tuning_y_offset: float = 0.0
var tuning_yaw_deg: float = 0.0
var procedural_enabled: bool = true
var stage_active: bool = true
var base_fit_scale: float = 1.0
var base_fit_offset: Vector3 = Vector3.ZERO

# Live AI state & voice
var desired_state: String = "IDLE"
var active_state: String = "IDLE"
var state_dwell_sec: float = 10.0
var micro_idle_timer: float = 0.0
var micro_idle_remaining: float = 0.0
var micro_idle_index: int = 0
var voice_rms_raw: float = 0.0
var voice_rms_smooth: float = 0.0
var theme_accent: Color = Color(0.0, 0.88, 1.0)
var current_hud_color: Color = Color(0.0, 0.88, 1.0)

# Camera, orbit & interactive touch Look-At
var elapsed_sec: float = 0.0
var orbit_yaw_rad: float = 0.0
var orbit_target_rad: float = 0.0
var orbit_idle_sec: float = 10.0
var touch_down_pos: Vector2 = Vector2.ZERO
var touch_down_ms: int = 0
var touch_dragging: bool = false
var touch_look_norm: Vector2 = Vector2.ZERO
var touch_look_hold_sec: float = 0.0
var touch_look_weight: float = 0.0
var head_yaw_cur: float = 0.0
var head_pitch_cur: float = 0.0
var head_roll_cur: float = 0.0

# Smoothed AnimationTree & camera state
var cur_calm_blend: float = 0.0
var cur_time_scale: float = 0.95
var cam_pos_cur: Vector3 = Vector3(0.0, 1.22, 3.68)
var cam_look_cur: Vector3 = Vector3(0.0, 1.10, 0.0)


func _ready() -> void:
	_build_studio_pbr_environment()
	_build_iron_man_hud_chamber()
	_build_camera()
	_connect_android_bridge()


func _build_studio_pbr_environment() -> void:
	# Neutral dark studio sky for true metallic PBR reflections on Hulkbuster gold/red & Gundam white/gold!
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
	# Neutral balanced ambient + sky reflections -> ZERO cyan color washout!
	env_res.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env_res.ambient_light_color = Color(0.95, 0.96, 1.0)
	env_res.ambient_light_energy = 0.42
	env_res.reflected_light_source = Environment.REFLECTION_SOURCE_SKY
	env_res.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	env_res.tonemap_exposure = 0.94
	# High threshold (1.45) so ONLY emissive Iron Man HUD rings bloom; white Unicorn armor stays razor sharp!
	env_res.glow_enabled = true
	env_res.glow_intensity = 0.58
	env_res.glow_strength = 0.85
	env_res.glow_bloom = 0.02
	env_res.glow_hdr_threshold = 1.45
	env_res.glow_blend_mode = Environment.GLOW_BLEND_MODE_ADDITIVE

	world_env = WorldEnvironment.new()
	world_env.environment = env_res
	add_child(world_env)

	# 1. Clean Warm-Neutral Studio Key Light (soft ground shadow, true colors)
	key_light = DirectionalLight3D.new()
	key_light.light_color = Color(1.0, 0.98, 0.96)
	key_light.light_energy = 1.12
	key_light.shadow_enabled = true
	key_light.shadow_blur = 2.4
	key_light.shadow_opacity = 0.48
	key_light.rotation_degrees = Vector3(-34.0, -26.0, 0.0)
	add_child(key_light)

	# 2. Subtle Crisp Studio Rim Backlight (mostly neutral white so red/white armor stays true!)
	rim_light = DirectionalLight3D.new()
	rim_light.light_color = Color(0.86, 0.94, 1.0)
	rim_light.light_energy = 0.62
	rim_light.shadow_enabled = false
	rim_light.rotation_degrees = Vector3(-16.0, 146.0, 0.0)
	add_child(rim_light)

	# 3. Gentle Neutral Fill Light (keeps shadow-side details crisp without blowing highlights)
	fill_light = DirectionalLight3D.new()
	fill_light.light_color = Color(0.92, 0.95, 1.0)
	fill_light.light_energy = 0.34
	fill_light.shadow_enabled = false
	fill_light.rotation_degrees = Vector3(-12.0, 56.0, 0.0)
	add_child(fill_light)

	# 4. Subtle Pedestal Floor Bounce (short range 1.55m -> kisses boots only, never washes chest/face)
	floor_glow_light = OmniLight3D.new()
	floor_glow_light.position = Vector3(0.0, 0.18, 0.25)
	floor_glow_light.light_color = Color(0.20, 0.88, 1.0)
	floor_glow_light.light_energy = 0.24
	floor_glow_light.omni_range = 1.55
	floor_glow_light.omni_attenuation = 1.8
	add_child(floor_glow_light)


func _build_iron_man_hud_chamber() -> void:
	# ---- A. Giant Iron Man J.A.R.V.I.S. Holographic HUD Backdrop Wall ----
	var bg_shader := Shader.new()
	bg_shader.code = """
shader_type spatial;
render_mode unshaded, cull_disabled, depth_draw_never;

uniform vec3 hud_color : source_color = vec3(0.0, 0.88, 1.0);
uniform float time_sec = 0.0;
uniform float voice_energy = 0.0;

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

	// Deep Stark Lab radial dark-navy backdrop
	vec3 bg = mix(vec3(0.014, 0.048, 0.105), vec3(0.004, 0.010, 0.024), clamp(r * 0.92, 0.0, 1.0));

	// Subtle illuminated Hex-Grid across Stark chamber
	float hx = hex_grid(p * 7.5 + vec2(0.0, time_sec * 0.04));
	float hex_mask = smoothstep(1.35, 0.15, r);
	vec3 col = bg + hud_color * hx * hex_mask * 0.095;

	// Giant J.A.R.V.I.S. Segmented Rotating Holographic Rings behind robot
	float pulse = 1.0 + voice_energy * 0.04;

	// Outer thin degree-tick ring
	float r1 = abs(r - 0.72 * pulse);
	float tick1 = step(0.45, fract((ang + time_sec * 0.12) * 18.0 / 6.28318));
	float ring1 = smoothstep(0.009, 0.002, r1) * (0.28 + 0.72 * tick1);

	// Mid thick counter-rotating Stark arc segments
	float r2 = abs(r - 0.57 * pulse);
	float seg2 = smoothstep(0.15, 0.25, sin(ang * 3.0 - time_sec * 0.48)) * step(-0.2, cos(ang * 6.0 - time_sec * 0.48));
	float ring2 = smoothstep(0.015, 0.003, r2) * (0.18 + 0.82 * seg2);

	// Inner precision data ring + voice waveform shimmer
	float r3 = abs(r - (0.41 + sin(ang * 12.0 + time_sec * 2.8) * 0.007 * (0.3 + voice_energy)));
	float seg3 = smoothstep(-0.1, 0.2, sin(ang * 5.0 + time_sec * 0.75));
	float ring3 = smoothstep(0.008, 0.002, r3) * (0.25 + 0.75 * seg3);

	// Faint core reactor aura behind chest
	float core_aura = exp(-r * 3.4) * (0.16 + voice_energy * 0.22);

	// Crosshair axis hairlines + subtle vertical radar sweep
	float cross_h = smoothstep(0.0035, 0.0, abs(d.y)) * smoothstep(0.90, 0.44, r) * smoothstep(0.32, 0.46, r);
	float cross_v = smoothstep(0.0035, 0.0, abs(d.x)) * smoothstep(0.90, 0.44, r) * smoothstep(0.32, 0.46, r);
	float scan_y = fract(time_sec * 0.14) * 2.2 - 1.1;
	float scan_line = exp(-abs(p.y - scan_y) * 24.0) * 0.14 * hex_mask;

	// Corner tactical HUD brackets
	vec2 ap = abs(p);
	float bx = smoothstep(0.008, 0.002, abs(ap.x - 0.76)) * step(0.58, ap.y) * step(ap.y, 0.82);
	float by = smoothstep(0.008, 0.002, abs(ap.y - 0.82)) * step(0.54, ap.x) * step(ap.x, 0.76);
	float brackets = clamp(bx + by, 0.0, 1.0) * 0.55;

	float hud_sum = ring1 * 0.55 + ring2 * 0.85 + ring3 * 0.70 + (cross_h + cross_v) * 0.35 + brackets + scan_line;
	// In unshaded spatial shaders, ALBEDO > glow_hdr_threshold (1.45) triggers clean HDR Bloom on HUD lines only!
	col += hud_color * (hud_sum * (1.45 + voice_energy * 0.85) + core_aura);

	ALBEDO = col;
}
"""
	hud_backdrop_mat = ShaderMaterial.new()
	hud_backdrop_mat.shader = bg_shader
	hud_backdrop_mat.set_shader_parameter("hud_color", theme_accent)

	var bg_quad := QuadMesh.new()
	bg_quad.size = Vector2(5.4, 6.2)
	var bg_node := MeshInstance3D.new()
	bg_node.mesh = bg_quad
	bg_node.material_override = hud_backdrop_mat
	bg_node.position = Vector3(0.0, 1.25, -2.25)
	bg_node.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	add_child(bg_node)

	# ---- B. Rotating 3D Turntable + Iron Man Arc-Reactor Pedestal ----
	stage_turntable = Node3D.new()
	stage_turntable.name = "StageTurntable"
	add_child(stage_turntable)

	# Dark reflective metallic floor disc (catches soft robot shadow cleanly)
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

	# Custom Arc-Reactor Holographic Floor Projection Disc (y = +0.003)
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

	float outer_arc = smoothstep(0.025, 0.005, abs(r - 0.88)) * (0.35 + 0.65 * step(0.3, sin(ang * 6.0 + time_sec * 0.7)));
	float tick_ring = smoothstep(0.022, 0.004, abs(r - 0.70)) * step(0.5, fract((ang - time_sec * 0.25) * 24.0 / 6.28318));
	float inner_ring = smoothstep(0.020, 0.004, abs(r - 0.44)) * (0.45 + 0.55 * sin(ang * 4.0 + time_sec * 1.1));
	float spokes = smoothstep(0.015, 0.002, abs(sin(ang * 4.0))) * smoothstep(0.88, 0.46, r) * smoothstep(0.24, 0.44, r) * 0.35;
	float fade = smoothstep(1.0, 0.90, r);

	float alpha = clamp((outer_arc + tick_ring * 0.75 + inner_ring * 0.85 + spokes) * fade, 0.0, 1.0);
	ALBEDO = hud_color * (1.95 + voice_energy * 1.15);
	ALPHA = alpha * (0.76 + voice_energy * 0.22);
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

	# 3 Crisp Physical 3D Glowing Hologram Rings hovering around pedestal edge
	ring_outer = _make_holo_ring(1.26, 1.285, 0.015, 2.1)
	ring_mid = _make_holo_ring(0.96, 0.98, 0.032, 1.8)
	ring_inner = _make_holo_ring(0.62, 0.638, 0.010, 2.2)
	stage_turntable.add_child(ring_outer)
	stage_turntable.add_child(ring_mid)
	stage_turntable.add_child(ring_inner)

	# Crisp Small Floating Stark Hologram Sparks (GPUParticles3D)
	particles = GPUParticles3D.new()
	particles.amount = 34
	particles.lifetime = 3.8
	particles.preprocess = 1.2
	particles.position = Vector3(0.0, 0.05, 0.0)

	var p_proc := ParticleProcessMaterial.new()
	p_proc.emission_shape = ParticleProcessMaterial.EMISSION_SHAPE_RING
	p_proc.emission_ring_radius = 1.20
	p_proc.emission_ring_inner_radius = 0.72
	p_proc.emission_ring_height = 0.12
	p_proc.direction = Vector3(0.0, 1.0, 0.0)
	p_proc.spread = 12.0
	p_proc.initial_velocity_min = 0.25
	p_proc.initial_velocity_max = 0.58
	p_proc.gravity = Vector3(0.0, 0.06, 0.0)
	p_proc.scale_min = 0.45
	p_proc.scale_max = 1.05
	particles.process_material = p_proc

	var p_mesh := SphereMesh.new()
	p_mesh.radius = 0.010
	p_mesh.height = 0.020
	p_mesh.radial_segments = 8
	p_mesh.rings = 4
	particle_mat = StandardMaterial3D.new()
	particle_mat.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	particle_mat.blend_mode = BaseMaterial3D.BLEND_MODE_ADD
	particle_mat.albedo_color = Color(0.25, 0.92, 1.0, 0.85)
	particle_mat.emission_enabled = true
	particle_mat.emission = Color(0.25, 0.92, 1.0)
	particle_mat.emission_energy_multiplier = 2.2
	p_mesh.material = particle_mat
	particles.draw_pass_1 = p_mesh
	stage_turntable.add_child(particles)

	model_holder = Node3D.new()
	model_holder.name = "ModelHolder"
	stage_turntable.add_child(model_holder)


func _make_holo_ring(inner_r: float, outer_r: float, y_pos: float, glow_energy: float) -> MeshInstance3D:
	var torus := TorusMesh.new()
	torus.inner_radius = inner_r
	torus.outer_radius = outer_r
	torus.rings = 56
	torus.ring_segments = 10

	var mat := StandardMaterial3D.new()
	mat.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	mat.blend_mode = BaseMaterial3D.BLEND_MODE_ADD
	mat.albedo_color = Color(0.15, 0.90, 1.0, 0.88)
	mat.emission_enabled = true
	mat.emission = Color(0.15, 0.90, 1.0)
	mat.emission_energy_multiplier = glow_energy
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
	camera.fov = 38.0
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
		bridge.onGodotReady()
	else:
		_queue_glb_load("res://models/bk_avatar.glb")


# ---- Android Bridge Signal Handlers (NEVER mutate 52MB GPU buffers inside signal callbacks!) ----

func _on_bridge_avatar_load(path: String, _is_mixamo_bk: bool, s: float, y_off: float, yaw: float, proc: bool) -> void:
	tuning_scale = clampf(s, 0.45, 2.0)
	tuning_y_offset = clampf(y_off, -0.9, 0.9)
	tuning_yaw_deg = yaw
	procedural_enabled = proc
	_queue_glb_load(path)


func _on_bridge_avatar_tuning(s: float, y_off: float, yaw: float, proc: bool) -> void:
	tuning_scale = clampf(s, 0.45, 2.0)
	tuning_y_offset = clampf(y_off, -0.9, 0.9)
	tuning_yaw_deg = yaw
	procedural_enabled = proc
	_apply_model_transform()
	if look_mod != null and is_instance_valid(look_mod):
		look_mod.active = procedural_enabled


func _on_bridge_avatar_state(state_name: String) -> void:
	var norm := state_name.strip_edges().to_upper()
	if norm.is_empty():
		norm = "IDLE"
	desired_state = norm


func _on_bridge_voice_rms(rms: float) -> void:
	voice_rms_raw = clampf(rms, 0.0, 1.0)


func _on_bridge_stage_active(active: bool) -> void:
	stage_active = active
	# Keep _process running so pending model swaps & tuning updates never stall!
	if particles != null:
		particles.emitting = active


func _on_bridge_theme_accent(r: float, g: float, b: float) -> void:
	theme_accent = Color(clampf(r, 0.0, 1.0), clampf(g, 0.0, 1.0), clampf(b, 0.0, 1.0))


func _queue_glb_load(path: String) -> void:
	pending_load_path = path
	pending_load_phase = 1


# ---- Safe Deferred 2-Phase GLB Loader (Prevents Adreno GLThread SIGSEGV on 52MB Models!) ----

func _step_pending_load() -> bool:
	if pending_load_phase == 0 or pending_load_path.is_empty():
		return false

	if pending_load_phase == 1:
		# Phase 1: Cleanly shut down old AnimationTree & immediately free old 52MB VRAM BEFORE allocating next!
		_free_current_model_safely()
		pending_load_phase = 2
		return true

	if pending_load_phase == 2:
		# Phase 2: Give OpenGL ES 3 one frame to flush freed VBOs & textures cleanly
		pending_load_phase = 3
		return true

	# Phase 3: Parse & mount new GLB cleanly
	var target := pending_load_path
	pending_load_path = ""
	pending_load_phase = 0
	_load_glb_now(target)
	return true


func _free_current_model_safely() -> void:
	if anim_tree != null and is_instance_valid(anim_tree):
		anim_tree.active = false
	if look_mod != null and is_instance_valid(look_mod):
		look_mod.active = false
	look_mod = null
	state_to_clip.clear()
	has_multi_clips = false
	anim_tree = null
	sm_playback = null
	anim_player = null
	if current_model_root != null and is_instance_valid(current_model_root):
		if current_model_root.get_parent() != null:
			current_model_root.get_parent().remove_child(current_model_root)
		current_model_root.free()
	current_model_root = null


func _load_glb_now(path: String) -> void:
	var target_path := path
	if not FileAccess.file_exists(target_path):
		target_path = "res://models/bk_avatar.glb"
	if not FileAccess.file_exists(target_path):
		_report_error("Model file not found: " + path)
		return

	var bytes := FileAccess.get_file_as_bytes(target_path)
	if bytes.size() < 64:
		_report_error("Empty or corrupt GLB: " + target_path)
		return

	var gltf_doc := GLTFDocument.new()
	var gltf_state := GLTFState.new()
	var err := gltf_doc.append_from_buffer(bytes, "", gltf_state)
	if err != OK:
		_report_error("GLTF parse error %d for %s" % [err, target_path])
		return

	var root := gltf_doc.generate_scene(gltf_state)
	if root == null or not (root is Node3D):
		_report_error("Failed to generate 3D scene for " + target_path)
		return

	current_model_root = root as Node3D
	loaded_model_path = target_path
	model_holder.add_child(current_model_root)

	# 1. Quaternion continuity fix + SLERP seamless loop weld + AnimationTree
	anim_player = _find_animation_player(current_model_root)
	var anim_count := 0
	var welded_count := 0
	if anim_player != null:
		anim_count = anim_player.get_animation_list().size()
		welded_count = _weld_and_stabilize_animations(anim_player)
		_build_animation_tree(current_model_root, anim_player)

	# 2. Measure true AABB & plant robot feet cleanly on y = 0.0
	current_model_root.force_update_transform()
	_compute_hero_auto_fit(current_model_root)
	_apply_model_transform()

	# 3. Attach silky BkGentleLookModifier (Head/Neck clamped post-animation rotation, zero twitch!)
	var skel := _find_skeleton(current_model_root)
	var rigged_bones := 0
	if skel != null:
		rigged_bones = _attach_gentle_look_modifier(skel)

	# Reset state cleanly
	active_state = "IDLE"
	state_dwell_sec = 10.0
	micro_idle_timer = 0.0
	micro_idle_remaining = 0.0
	_travel_to_state(desired_state)

	if bridge != null:
		var detail := "weld=%d lookBones=%d" % [welded_count, rigged_bones]
		bridge.onAvatarLoaded(anim_count, detail)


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
				# CRITICAL: Use INTERPOLATION_LINEAR (true Quaternion SLERP) — NEVER CUBIC on Mixamo 30fps tracks!
				anim.track_set_interpolation_type(track_idx, Animation.INTERPOLATION_LINEAR)

				# Step 1: Fix quaternion hemisphere flips (q vs -q) across entire clip so bones NEVER snap 360 deg!
				var q_prev: Quaternion = anim.track_get_key_value(track_idx, 0)
				for k in range(1, kcount):
					var qk: Quaternion = anim.track_get_key_value(track_idx, k)
					if q_prev.dot(qk) < 0.0:
						qk = -qk
						anim.track_set_key_value(track_idx, k, qk)
					q_prev = qk

				# Step 2: Seamlessly slerp tail back to frame 0 for infinite butter-smooth loop!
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

	var all_states := ["IDLE", "LISTENING", "THINKING", "SPEAKING", "HAPPY", "CURIOUS", "ALERT", "SURPRISED", "WAVING"]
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
	anim_tree.set("parameters/TimeScale/scale", 0.95)


func _resolve_clip_name(state: String, upper_map: Dictionary, default_clip: String) -> String:
	if upper_map.has(state):
		return upper_map[state]
	for k in upper_map.keys():
		if String(k).contains(state):
			return upper_map[k]
	var fallbacks := {
		"WAVING": ["HAPPY", "AGREE", "SPEAKING", "IDLE"],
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


func _attach_gentle_look_modifier(skel: Skeleton3D) -> int:
	var head_idx := -1
	var neck_idx := -1
	for i in range(skel.get_bone_count()):
		var n := _norm_bone(skel.get_bone_name(i))
		if n.is_empty() or n.contains("end") or n.contains("top") or n.contains("nub") or n.contains("eye"):
			continue
		if head_idx < 0 and (n == "head" or n.ends_with("_head") or n == "bip01head"):
			head_idx = i
		elif neck_idx < 0 and (n == "neck" or n == "neck1" or n.ends_with("_neck") or n == "bip01neck"):
			neck_idx = i
	if head_idx < 0 and neck_idx < 0:
		return 0
	look_mod = BkGentleLookModifier.new()
	look_mod.head_idx = head_idx
	look_mod.neck_idx = neck_idx
	look_mod.active = procedural_enabled
	skel.add_child(look_mod)
	return (1 if head_idx >= 0 else 0) + (1 if neck_idx >= 0 else 0)


# ---- Touch Orbit + Interactive Gentle Look-At + Tap Greeting ----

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
			touch_down_pos = ev.position
			touch_down_ms = Time.get_ticks_msec()
			touch_dragging = true
			touch_look_norm = norm
			touch_look_hold_sec = 3.0
		else:
			touch_dragging = false
			var dist := ev.position.distance_to(touch_down_pos)
			var dt_ms := Time.get_ticks_msec() - touch_down_ms
			if dist < 24.0 and dt_ms < 280:
				touch_look_norm = norm
				touch_look_hold_sec = 3.2
				if bridge != null:
					bridge.onAvatarTapped()

	elif event is InputEventScreenDrag:
		var ev := event as InputEventScreenDrag
		var norm := Vector2((ev.position.x / vp_size.x) * 2.0 - 1.0, (ev.position.y / vp_size.y) * 2.0 - 1.0)
		touch_look_norm = norm
		touch_look_hold_sec = 2.6
		orbit_target_rad = clampf(orbit_target_rad + ev.relative.x * 0.0072, -1.65, 1.65)
		orbit_idle_sec = 0.0


# ---- Per-Frame 60/120Hz Simulation ----

func _process(delta: float) -> void:
	# Always process safe deferred model swaps even right when returning from Settings!
	if _step_pending_load():
		return

	if not stage_active:
		return

	var dt := clampf(delta, 0.0, 0.1)
	elapsed_sec += dt
	state_dwell_sec += dt

	# 1. Smooth asymmetric voice RMS envelope
	var rms_speed := 14.0 if voice_rms_raw > voice_rms_smooth else 4.8
	voice_rms_smooth = _damp(voice_rms_smooth, voice_rms_raw, rms_speed, dt)

	# 2. State transitions & micro-idle
	_maybe_transition_state()
	_tick_micro_idle(dt)

	# 3. Smooth AnimationTree CalmBlend & TimeScale
	if anim_tree != null and is_instance_valid(anim_tree):
		var target_calm := 0.0
		var target_speed := 0.94
		match active_state:
			"IDLE":
				target_calm = 0.0
				target_speed = 0.88 if micro_idle_remaining > 0.0 else 0.94
			"LISTENING":
				target_calm = 0.45 if has_multi_clips else 0.0
				target_speed = 0.65
			"THINKING":
				target_calm = 0.26 if has_multi_clips else 0.0
				target_speed = 0.80
			"SPEAKING":
				target_calm = 0.16 if has_multi_clips else 0.0
				target_speed = 0.94 + voice_rms_smooth * 0.12
			"CURIOUS":
				target_calm = 0.22 if has_multi_clips else 0.0
				target_speed = 0.84
			"HAPPY", "WAVING":
				target_calm = 0.10 if has_multi_clips else 0.0
				target_speed = 0.95
			"ALERT", "SURPRISED":
				target_calm = 0.12 if has_multi_clips else 0.0
				target_speed = 1.02

		cur_calm_blend = _damp(cur_calm_blend, target_calm, 3.6, dt)
		cur_time_scale = _damp(cur_time_scale, target_speed, 4.0, dt)
		anim_tree.set("parameters/CalmBlend/blend_amount", cur_calm_blend)
		anim_tree.set("parameters/TimeScale/scale", cur_time_scale)

	# 4. Gentle Clamped Head/Neck Look-At & Voice Nods (zero fighting with AnimationTree!)
	if touch_look_hold_sec > 0.0:
		touch_look_hold_sec = maxf(0.0, touch_look_hold_sec - dt)
		touch_look_weight = _damp(touch_look_weight, 1.0, 8.0, dt)
	else:
		touch_look_weight = _damp(touch_look_weight, 0.0, 2.2, dt)

	var tgt_yaw_deg := 0.0
	var tgt_pitch_deg := 0.0
	var tgt_roll_deg := 0.0
	if procedural_enabled:
		match active_state:
			"IDLE":
				tgt_yaw_deg = sin(elapsed_sec * 0.42) * 5.5 + sin(elapsed_sec * 1.01) * 2.0
				tgt_pitch_deg = sin(elapsed_sec * 0.65) * 2.2
			"LISTENING":
				tgt_yaw_deg = sin(elapsed_sec * 0.8) * 3.5
				tgt_pitch_deg = 2.5 + voice_rms_smooth * 3.5
				tgt_roll_deg = 4.2
			"THINKING":
				tgt_yaw_deg = 7.0 * sin(elapsed_sec * 0.6) + 3.0
				tgt_pitch_deg = -4.5
				tgt_roll_deg = -3.0
			"SPEAKING":
				var e := 0.25 + voice_rms_smooth * 0.75
				tgt_pitch_deg = sin(elapsed_sec * 5.0) * 4.0 * e + voice_rms_smooth * 3.0
				tgt_yaw_deg = sin(elapsed_sec * 1.5) * 6.0 * e
				tgt_roll_deg = sin(elapsed_sec * 2.0) * 2.5 * e
		if touch_look_weight > 0.005:
			tgt_yaw_deg = lerpf(tgt_yaw_deg, touch_look_norm.x * 16.0, touch_look_weight * 0.85)
			tgt_pitch_deg = lerpf(tgt_pitch_deg, touch_look_norm.y * 9.5, touch_look_weight * 0.80)

	head_yaw_cur = _damp(head_yaw_cur, clampf(tgt_yaw_deg, -16.0, 16.0), 5.5, dt)
	head_pitch_cur = _damp(head_pitch_cur, clampf(tgt_pitch_deg, -10.0, 10.0), 6.0, dt)
	head_roll_cur = _damp(head_roll_cur, clampf(tgt_roll_deg, -7.0, 7.0), 4.5, dt)
	if look_mod != null and is_instance_valid(look_mod):
		look_mod.yaw_rad = deg_to_rad(head_yaw_cur)
		look_mod.pitch_rad = deg_to_rad(head_pitch_cur)
		look_mod.roll_rad = deg_to_rad(head_roll_cur)

	# 5. Spring-damped turntable orbit
	if not touch_dragging:
		orbit_idle_sec += dt
		if orbit_idle_sec > 5.5:
			orbit_target_rad = _damp(orbit_target_rad, 0.0, 1.4, dt)
	orbit_yaw_rad = _damp(orbit_yaw_rad, orbit_target_rad, 6.5, dt)
	stage_turntable.rotation.y = orbit_yaw_rad

	# 6. Smooth Cinematic Camera Dolly Zoom
	var goal_cam := Vector3(0.0, 1.22, 3.68)
	var goal_look := Vector3(0.0, 1.10, 0.0)
	match active_state:
		"LISTENING":
			goal_cam = Vector3(0.0, 1.30, 3.24)
			goal_look = Vector3(0.0, 1.20, 0.0)
		"SPEAKING":
			goal_cam = Vector3(0.0, 1.28, 3.30 - voice_rms_smooth * 0.06)
			goal_look = Vector3(0.0, 1.18, 0.0)
		"THINKING":
			goal_cam = Vector3(0.14, 1.24, 3.74)
			goal_look = Vector3(0.0, 1.14, 0.0)
		"HAPPY", "WAVING":
			goal_cam = Vector3(0.0, 1.26, 3.44)
			goal_look = Vector3(0.0, 1.16, 0.0)

	goal_cam.x += sin(elapsed_sec * 0.50) * 0.03
	goal_cam.y += sin(elapsed_sec * 0.80) * 0.018
	cam_pos_cur = cam_pos_cur.lerp(goal_cam, 1.0 - exp(-2.8 * dt))
	cam_look_cur = cam_look_cur.lerp(goal_look, 1.0 - exp(-3.0 * dt))
	camera.position = cam_pos_cur
	camera.look_at(cam_look_cur, Vector3.UP)

	# 7. Update Iron Man J.A.R.V.I.S. Hologram Chamber & Subtle Studio Lights
	_update_iron_man_hud_and_lights(dt)


func _maybe_transition_state() -> void:
	if desired_state == active_state:
		return
	var urgent := desired_state == "SPEAKING" or desired_state == "ALERT" or desired_state == "WAVING"
	if not urgent and state_dwell_sec < 0.72:
		return
	active_state = desired_state
	state_dwell_sec = 0.0
	micro_idle_timer = 0.0
	micro_idle_remaining = 0.0
	_travel_to_state(active_state)


func _tick_micro_idle(dt: float) -> void:
	if not has_multi_clips or active_state != "IDLE":
		return
	if micro_idle_remaining > 0.0:
		micro_idle_remaining -= dt
		if micro_idle_remaining <= 0.0:
			_travel_to_state("IDLE")
			micro_idle_timer = 0.0
	else:
		micro_idle_timer += dt
		if micro_idle_timer >= 18.0:
			var picks := ["CURIOUS", "THINKING", "HAPPY"]
			var pick: String = picks[micro_idle_index % picks.size()]
			micro_idle_index += 1
			_travel_to_state(pick)
			micro_idle_remaining = 2.6


func _travel_to_state(state_name: String) -> void:
	if sm_playback == null:
		return
	var clip: String = state_to_clip.get(state_name, state_to_clip.get("IDLE", ""))
	if not clip.is_empty():
		sm_playback.travel(clip)


func _update_iron_man_hud_and_lights(dt: float) -> void:
	var target_hud := theme_accent
	var ring_spin := 0.32
	match active_state:
		"LISTENING":
			target_hud = Color(0.08, 0.98, 0.65)
			ring_spin = 0.85
		"THINKING":
			target_hud = Color(0.45, 0.55, 1.0)
			ring_spin = 1.25
		"SPEAKING":
			target_hud = theme_accent.lerp(Color(0.28, 0.96, 1.0), 0.35)
			ring_spin = 1.0 + voice_rms_smooth * 0.9
		"HAPPY", "WAVING":
			target_hud = Color(1.0, 0.78, 0.22)
			ring_spin = 0.95
		"ALERT", "SURPRISED":
			target_hud = Color(1.0, 0.24, 0.20)
			ring_spin = 1.65

	current_hud_color = current_hud_color.lerp(target_hud, 1.0 - exp(-4.5 * dt))

	# Drive Iron Man J.A.R.V.I.S. Backdrop & Arc-Reactor Floor Shaders!
	if hud_backdrop_mat != null:
		hud_backdrop_mat.set_shader_parameter("hud_color", current_hud_color)
		hud_backdrop_mat.set_shader_parameter("time_sec", elapsed_sec)
		hud_backdrop_mat.set_shader_parameter("voice_energy", voice_rms_smooth)
	if floor_hud_mat != null:
		floor_hud_mat.set_shader_parameter("hud_color", current_hud_color)
		floor_hud_mat.set_shader_parameter("time_sec", elapsed_sec)
		floor_hud_mat.set_shader_parameter("voice_energy", voice_rms_smooth)

	# Keep robot rim light 82% pure neutral white + 18% subtle HUD tint -> TRUE robot colors!
	rim_light.light_color = Color(0.92, 0.95, 1.0).lerp(current_hud_color, 0.18)
	rim_light.light_energy = _damp(rim_light.light_energy, 0.62 + voice_rms_smooth * 0.22, 6.0, dt)
	floor_glow_light.light_color = current_hud_color
	floor_glow_light.light_energy = _damp(floor_glow_light.light_energy, 0.24 + voice_rms_smooth * 0.22, 6.0, dt)

	# Spin & pulse physical 3D hologram pedestal rings
	ring_outer.rotation.y += dt * ring_spin
	ring_mid.rotation.y -= dt * ring_spin * 1.4
	ring_inner.rotation.y += dt * ring_spin * 1.9
	var pulse := 1.0 + voice_rms_smooth * 0.05 + sin(elapsed_sec * 2.0) * 0.01
	ring_inner.scale = Vector3(pulse, 0.22, pulse)

	var ring_glow := 1.9 + voice_rms_smooth * 1.1
	for rm in ring_mats:
		rm.albedo_color = Color(current_hud_color.r, current_hud_color.g, current_hud_color.b, 0.88)
		rm.emission = current_hud_color
		rm.emission_energy_multiplier = ring_glow

	if particle_mat != null:
		particle_mat.albedo_color = Color(current_hud_color.r, current_hud_color.g, current_hud_color.b, 0.82)
		particle_mat.emission = current_hud_color
		particle_mat.emission_energy_multiplier = 2.0 + voice_rms_smooth * 1.2
	if particles != null:
		particles.speed_scale = 0.78 + voice_rms_smooth * 0.95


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
