package com.example.client;

import com.example.SkinDeepState;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import java.util.Random;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Symbiote (tecla H): o jogador derrete numa gosma feita de bloquinhos com as cores da skin. Ela e fluida:
 * cada bloquinho e uma particula presa por uma mola ao seu lugar na gosma, entao o corpo balanca, estica e
 * escorre; e ela se molda ao terreno (contorna troncos, escorre por beiradas, cola em paredes e folhas).
 * Anda se empurrando com duas maos que esticam, plantam e puxam o corpo.
 *
 * - R (ou entrar na agua) desfaz: R volta ao normal; na agua vira o barco do Skin Deep.
 * - A hitbox encolhe e a velocidade cai no servidor (ver TemplateMod); a escalada e feita aqui.
 */
public final class Symbiote {
	// ---------------------------------------------------------------- ajustes
	private static final int N = 420;
	private static final float DURATION = 1.5f;
	/** Raio da gosma, em blocos. */
	private static final float RADIUS = 0.46f;
	/** Altura do monte no centro. */
	private static final float MOUND = 0.30f;
	/** Alcance de cada mao e velocidade de esticar / recolher. */
	private static final float REACH = 1.6f;
	private static final float EXTEND_TIME = 0.16f;
	private static final float RETRACT_TIME = 0.14f;
	private static final float HALF_BASE = 0.05f;
	private static final float HALF_TIP = 0.03f;
	private static final float WORLD_PX = (1.0f / 16.0f) * 0.9375f;

	private static final int IDLE = 0;
	private static final int EXTENDING = 1;
	private static final int PLANTED = 2;
	private static final int RETRACTING = 3;

	private static boolean active = false;
	private static float progress = 0.0f;
	private static long lastNanos = 0L;
	private static long renderNanos = 0L;

	// Gosma (valores fixos por bloquinho)
	private static final float[] BA = new float[N];
	private static final float[] BR = new float[N];
	private static final float[] BL = new float[N];
	private static final float[] BS = new float[N];
	private static final float[] BP = new float[N];
	private static final float[] BY = new float[N];
	private static final float[] BSHAPE = new float[N];
	private static final float[] BK = new float[N];

	static {
		Random rng = new Random(7771L);
		for (int i = 0; i < N; i++) {
			BA[i] = rng.nextFloat() * 6.2831855f;
			BR[i] = (float) Math.sqrt(rng.nextDouble()) * 0.95f;
			BL[i] = rng.nextFloat();
			BS[i] = (0.03f + rng.nextFloat() * 0.032f) * (1.0f - 0.3f * BR[i]);
			BP[i] = rng.nextFloat() * 6.2831855f;
			BY[i] = rng.nextFloat() * 6.2831855f;
			BSHAPE[i] = 1.0f + 0.22f * (float) Math.sin(BA[i] * 3.0f + rng.nextFloat() * 6.0f);
			BK[i] = rng.nextFloat();
		}
	}

	// Particulas (posicao e velocidade no mundo)
	private static final double[] SPX = new double[N];
	private static final double[] SPY = new double[N];
	private static final double[] SPZ = new double[N];
	private static final float[] SVX = new float[N];
	private static final float[] SVY = new float[N];
	private static final float[] SVZ = new float[N];
	private static boolean simInit = false;

	/** Maximo de segmentos por tentaculo. */
	private static final int SEGS = 34;

	/**
	 * Um tentaculo. Os bloquinhos dele sao particulas (com mola) que vao sendo criadas, uma por uma, ao longo do
	 * caminho ate o ponto de apoio, conforme ele estica; ao recolher, somem de tras para frente.
	 */
	private static final class Hand {
		int state = IDLE;
		float ext = 0.0f;
		float planted = 0.0f;
		double ax, ay, az;
		float side;
		/** No teto: posicao do tentaculo em volta do corpo (-1 ou 1 em cada eixo). */
		float slotX, slotY;
		final double[] px = new double[SEGS + 1];
		final double[] py = new double[SEGS + 1];
		final double[] pz = new double[SEGS + 1];
		final boolean[] alive = new boolean[SEGS + 1];
	}

	/** 4 tentaculos: em movimento usam-se ate 3 ao mesmo tempo (em qualquer direcao); no teto, sempre os 4. */
	private static final Hand[] HANDS = {new Hand(), new Hand(), new Hand(), new Hand()};
	static {
		for (int i = 0; i < HANDS.length; i++) {
			HANDS[i].side = i % 2 == 0 ? 1.0f : -1.0f;
			HANDS[i].slotX = i % 2 == 0 ? 1.0f : -1.0f;
			HANDS[i].slotY = i < 2 ? 1.0f : -1.0f;
		}
	}
	private static float lastSide = -1.0f;
	/** Superficie do quadro anterior: 0 chao, 1 parede, 2 teto. */
	private static int lastMode = 0;

	// Estado do quadro
	private static Vec3 lastPos = null;
	private static final Vector3f VEL = new Vector3f();
	private static final Vector3f DIR = new Vector3f(0, 0, 1);
	private static float speed = 0.0f;
	private static final Vector3f WALL_VEC = new Vector3f(0, 0, 1);
	private static final Vector3f NORMAL = new Vector3f(0, 1, 0);
	/** Deslocamento suavizado do ponto de contato (na superficie) em relacao aos pes do jogador. */
	private static final Vector3f OFFSET = new Vector3f();

	// Estado do tick (escalada)
	private static Direction wallDir = null;
	private static boolean climbing = false;
	/** Grudado no teto, de cabeca para baixo. */
	private static boolean ceiling = false;
	private static int grace = -1;
	private static Direction lastWall = null;

	private Symbiote() {}

	// ---------------------------------------------------------------- estado

	public static boolean isActive() {
		return active;
	}

	/** Esta transformado ou no meio da transformacao. */
	public static boolean isEngaged() {
		return active || progress > 0.0f;
	}

	public static boolean handHidden() {
		return progress >= 0.15f;
	}

	/** O modelo inteiro do jogador (camadas inclusive) some quando a gosma esta formada. */
	public static boolean hidesAll(int entityId) {
		Minecraft mc = Minecraft.getInstance();
		return progress >= 0.7f && mc.player != null && mc.player.getId() == entityId;
	}

	public static boolean affects(int entityId) {
		Minecraft mc = Minecraft.getInstance();
		return (active || progress > 0.0f) && mc.player != null && mc.player.getId() == entityId;
	}

	public static float bodyAlpha() {
		return 1.0f - smooth((progress - 0.15f) / 0.5f);
	}

	/** true = a forma atual e o cubo (V); false = a gosma (H). */
	private static boolean cubeForm = false;
	/** R no cubo: ao terminar de desfazer, sai tambem dos bloquinhos e volta ao personagem normal. */
	private static boolean pendingNormal = false;

	public static void toggle(Minecraft mc) {
		toggle(mc, false);
	}

	/** H (gosma) ou V (cubo): so a partir do corpo de bloquinhos; apertar de novo volta aos bloquinhos. */
	public static void toggle(Minecraft mc, boolean cube) {
		if (mc.player == null) {
			return;
		}
		if (!active) {
			if (progress > 0.0f) {
				return; // ainda desfazendo
			}
			if (mc.player.isInWater() || mc.player.isDeadOrDying()) {
				return; // na agua nao transforma
			}
			if (!BlockBody.isAssembled()) {
				// so quem ja esta em bloquinhos vira gosma/cubo
				mc.gui.hud.setOverlayMessage(Component.translatable("message.template-mod.need_blocks"), false);
				return;
			}
			BlockBody.setSuspended(true); // o corpo de bloquinhos "derrete" na nova forma
			cubeForm = cube;
			pendingNormal = false;
			active = true;
		} else if (cubeForm == cube) {
			active = false;
			releaseHold(mc); // ao desvirar, volta ao corpo de bloquinhos quando terminar
		}
	}

	/** R: na gosma volta aos bloquinhos; no cubo sai de tudo e volta ao personagem normal. */
	public static void pressR(Minecraft mc) {
		if (!active) {
			return;
		}
		if (cubeForm) {
			pendingNormal = true;
			active = false;
			releaseHold(mc);
		} else {
			toggle(mc, false);
		}
	}

	private static void releaseHold(Minecraft mc) {
		wallDir = null;
		climbing = false;
		ceiling = false;
		grace = -1;
		for (Hand h : HANDS) {
			h.state = IDLE;
			h.ext = 0.0f;
		}
		if (mc.player != null) {
			SkinDeepState.setSymbiote(mc.player.getUUID(), false);
		}
	}

	/** Entrou na agua: a gosma some na hora e o corpo vira o barco do Skin Deep. */
	private static void exitToBoat(Minecraft mc) {
		pendingNormal = false;
		active = false;
		progress = 0.0f;
		simInit = false;
		releaseHold(mc);
		BlockBody.setSuspended(false); // o corpo de bloquinhos volta e vira barco na agua
	}

	public static void reset() {
		pendingNormal = false;
		cubeForm = false;
		BlockBody.setSuspended(false);
		active = false;
		progress = 0.0f;
		wallDir = null;
		climbing = false;
		ceiling = false;
		grace = -1;
		lastPos = null;
		simInit = false;
		for (Hand h : HANDS) {
			h.state = IDLE;
			h.ext = 0.0f;
		}
	}

	private static float smooth(float x) {
		x = Math.clamp(x, 0.0f, 1.0f);
		return x * x * (3.0f - 2.0f * x);
	}

	private static void advance() {
		long now = System.nanoTime();
		if (lastNanos == 0L) {
			lastNanos = now;
		}
		float dt = Math.min((now - lastNanos) / 1.0e9f, 0.1f);
		lastNanos = now;
		progress = Math.clamp(progress + (active ? dt : -dt) / DURATION, 0.0f, 1.0f);
		if (!active && progress <= 0.0f) {
			BlockBody.setSuspended(false); // terminou de desvirar: volta ao corpo de bloquinhos
			if (pendingNormal) {
				pendingNormal = false;
				Minecraft mc = Minecraft.getInstance();
				if (mc.player != null && BlockBody.isActive()) {
					BlockBody.toggle(mc); // bloquinhos caem e o personagem volta ao normal
				}
			}
		}
	}

	// ------------------------------------------------------------------ tick

	/** Tem algo solido (qualquer bloco, folhas inclusive; liquido nao) encostado nesse lado do jogador? */
	private static boolean wallAt(Minecraft mc, LocalPlayer p, Direction d) {
		return !mc.level.noCollision(p, p.getBoundingBox().move(d.getStepX() * 0.07, 0.0, d.getStepZ() * 0.07));
	}

	/** Chamado todo tick do cliente: escalada de parede, agua e aviso ao servidor. */
	public static void tick(Minecraft mc) {
		advance();
		LocalPlayer p = mc.player;
		if (p == null || mc.level == null) {
			return;
		}
		// A hitbox vira o proprio cubo (0,9 x 0,9) quando ele esta formado: assim ele colide com os blocos.
		boolean cubeNow = active && progress >= 0.8f && cubeForm && !p.isDeadOrDying() && !p.isInWater();
		if (cubeNow != SkinDeepState.isCube(p.getUUID())) {
			SkinDeepState.setCube(p.getUUID(), cubeNow);
			p.refreshDimensions();
		}
		if (p.isDeadOrDying()) {
			if (active || progress > 0.0f) {
				reset();
			}
			SkinDeepState.setSymbiote(p.getUUID(), false);
			return;
		}
		if (isEngaged() && p.isInWater() && !p.isPassenger()) {
			exitToBoat(mc);
			return;
		}
		boolean formed = active && progress >= 0.5f;
		SkinDeepState.setSymbiote(p.getUUID(), formed && !cubeForm);
		if (!formed || cubeForm || p.getAbilities().flying || p.isPassenger() || p.isInLava()) {
			wallDir = null;
			climbing = false;
			ceiling = false;
			grace = -1;
			return;
		}

		boolean up = mc.options.keyUp.isDown() || mc.options.keyJump.isDown();
		boolean down = mc.options.keyDown.isDown();
		boolean sneak = mc.options.keyShift.isDown();

		Direction found = null;
		if (climbing && lastWall != null && wallAt(mc, p, lastWall)) {
			found = lastWall;
		} else {
			for (Direction d : Direction.Plane.HORIZONTAL) {
				if (wallAt(mc, p, d)) {
					found = d;
					break;
				}
			}
		}

		Vec3 m = p.getDeltaMovement();

		if (!climbing && found != null && p.horizontalCollision && up) {
			climbing = true;
			grace = -1;
		}
		if (climbing && down && p.onGround()) {
			climbing = false;
			ceiling = false;
		}

		if (climbing && found != null) {
			grace = -1;
			lastWall = found;
			wallDir = found;
			double vy = sneak ? 0.0 : up ? 0.17 : down ? -0.15 : 0.0;
			// pequeno empurrao contra a parede para manter o contato
			p.setDeltaMovement(m.x + found.getStepX() * 0.01, vy, m.z + found.getStepZ() * 0.01);
			p.resetFallDistance();
		} else if (climbing) {
			// Perdeu a parede: topo ou quina. Um empurrao curto contorna a quina ou passa por cima da borda.
			if (grace < 0) {
				grace = 6;
			}
			if (grace > 0 && lastWall != null) {
				grace--;
				wallDir = lastWall;
				p.setDeltaMovement(m.x * 0.5 + lastWall.getStepX() * 0.09, up ? 0.14 : 0.0,
					m.z * 0.5 + lastWall.getStepZ() * 0.09);
				p.resetFallDistance();
			} else {
				climbing = false;
				grace = -1;
				wallDir = null;
			}
		} else {
			wallDir = null;
		}
	}

	// ------------------------------------------------------------- terreno

	private static boolean solidAt(Minecraft mc, BlockPos.MutableBlockPos bp, double x, double y, double z) {
		bp.set((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
		BlockState s = mc.level.getBlockState(bp);
		if (s.isAir() || SkinDeepState.isBarrierBlock(s.getBlock())) {
			return false;
		}
		VoxelShape sh = s.getCollisionShape(mc.level, bp);
		if (sh.isEmpty()) {
			return false;
		}
		AABB b = sh.bounds();
		double lx = x - bp.getX();
		double ly = y - bp.getY();
		double lz = z - bp.getZ();
		return lx >= b.minX && lx <= b.maxX && ly >= b.minY && ly <= b.maxY && lz >= b.minZ && lz <= b.maxZ;
	}

	/** Tira o ponto de dentro de blocos solidos, empurrando para fora (na direcao n). */
	private static void pushOut(Minecraft mc, BlockPos.MutableBlockPos bp, Vector3f t, Vector3f n) {
		for (int k = 0; k < 8 && solidAt(mc, bp, t.x, t.y, t.z); k++) {
			t.fma(0.08f, n);
		}
	}

	/**
	 * Molda o ponto na superficie: cola no que estiver atras (na direcao -n); se nao houver nada, escorre
	 * para baixo ate achar chao (beiradas, topos de tronco...). lift = altura extra acima da superficie.
	 */
	private static void conform(Minecraft mc, BlockPos.MutableBlockPos bp, Vector3f t, Vector3f n, float half,
			float lift) {
		pushOut(mc, bp, t, n);
		float x = t.x;
		float y = t.y;
		float z = t.z;
		for (float s = 0.0f; s <= 0.62f; s += 0.05f) {
			if (solidAt(mc, bp, x - n.x * s, y - n.y * s, z - n.z * s)) {
				float d = s - 0.025f;
				t.set(x - n.x * d + n.x * (half + lift), y - n.y * d + n.y * (half + lift),
					z - n.z * d + n.z * (half + lift));
				return;
			}
		}
		if (n.y < -0.5f) {
			return; // teto: nada atras, a gosma fica pendurada
		}
		if (n.y < 0.9f) {
			// parede sem nada atras (passou da borda): escorre ate o chao
			for (float s = 0.0f; s <= 1.4f; s += 0.1f) {
				if (solidAt(mc, bp, x, y - s, z)) {
					t.set(x, y - s + 0.05f + half + lift, z);
					return;
				}
			}
		} else {
			for (float s = 0.62f; s <= 1.4f; s += 0.1f) {
				if (solidAt(mc, bp, x, y - s, z)) {
					t.set(x, y - s + 0.05f + half + lift, z); // pinga pela beirada
					return;
				}
			}
		}
	}

	// -------------------------------------------------------------- desenho

	/** Itens a desenhar neste quadro: x, y, z (relativos a camera), meio-tamanho, quaternion (4), u, v. */
	private static final int STRIDE = 12;

	private static void put(float[] a, int count, float x, float y, float z, float half, Quaternionf q,
			float u, float v) {
		int o = count * STRIDE;
		a[o] = x;
		a[o + 1] = y;
		a[o + 2] = z;
		a[o + 3] = half;
		a[o + 4] = q.x;
		a[o + 5] = q.y;
		a[o + 6] = q.z;
		a[o + 7] = q.w;
		a[o + 8] = u;
		a[o + 9] = v;
	}

	/** Chamado todo quadro (LevelRenderEvents.COLLECT_SUBMITS). */
	public static void render(LevelRenderContext ctx) {
		advance();
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		if (p == null || mc.level == null || (!active && progress <= 0.0f)) {
			lastPos = null;
			simInit = false;
			renderNanos = 0L;
			return;
		}
		final long nowN = System.nanoTime();
		if (renderNanos == 0L) {
			renderNanos = nowN;
		}
		final float dt = Math.clamp((nowN - renderNanos) / 1.0e9f, 0.001f, 0.05f);
		renderNanos = nowN;
		final float t = (nowN % 1_000_000_000_000L) / 1.0e9f;
		final float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		final Vec3 cam = ctx.levelState().cameraRenderState.pos;
		final Vec3 pos = p.getPosition(partial);
		final BlockPos.MutableBlockPos bp = new BlockPos.MutableBlockPos();

		// ---- velocidade suavizada
		if (lastPos != null) {
			float k = Math.min(1.0f, dt * 12.0f);
			float rx = (float) ((pos.x - lastPos.x) / dt);
			float ry = (float) ((pos.y - lastPos.y) / dt);
			float rz = (float) ((pos.z - lastPos.z) / dt);
			if (Math.abs(rx) + Math.abs(ry) + Math.abs(rz) > 40.0f) {
				rx = ry = rz = 0.0f; // teleporte
				simInit = false;
			}
			VEL.x += (rx - VEL.x) * k;
			VEL.y += (ry - VEL.y) * k;
			VEL.z += (rz - VEL.z) * k;
		}
		lastPos = pos;
		if (cubeForm) {
			renderCube(ctx, mc, p, pos, cam, dt, t);
			return;
		}

		// ---- superficie (chao, parede ou teto), suavizada
		Direction wd = wallDir;
		if (wd != null) {
			WALL_VEC.set(wd.getStepX(), 0, wd.getStepZ());
		}
		final int mode = wd != null ? 1 : 0;
		float halfW = p.getBbWidth() * 0.5f;
		Vector3f nt;
		Vector3f offT;
		if (mode == 2) {
			nt = new Vector3f(0, -1, 0);
			offT = new Vector3f(0, p.getBbHeight() + 0.02f, 0);
		} else if (mode == 1) {
			nt = new Vector3f(-WALL_VEC.x, 0, -WALL_VEC.z);
			offT = new Vector3f(WALL_VEC.x * halfW, 0.30f, WALL_VEC.z * halfW);
		} else {
			nt = new Vector3f(0, 1, 0);
			offT = new Vector3f(0, 0, 0);
		}
		float sk = Math.min(1.0f, dt * 9.0f);
		NORMAL.lerp(nt, sk);
		if (NORMAL.lengthSquared() < 0.05f) {
			NORMAL.set(nt); // virada de 180 graus: evita o vetor nulo
		}
		NORMAL.normalize();
		OFFSET.lerp(offT, sk);
		float ox = (float) pos.x + OFFSET.x;
		float oy = (float) pos.y + OFFSET.y;
		float oz = (float) pos.z + OFFSET.z;
		final Vector3f n = new Vector3f(NORMAL);

		// ---- direcao do movimento no plano da superficie
		Vector3f vp = new Vector3f(VEL).fma(-VEL.dot(n), n);
		float vl = vp.length();
		speed += (vl - speed) * Math.min(1.0f, dt * 8.0f);
		if (vl > 0.25f) {
			vp.div(vl);
			if (DIR.dot(vp) < -0.2f) {
				DIR.set(vp); // ir para tras: os tentaculos aparecem atras, o corpo nao gira
			} else {
				DIR.lerp(vp, Math.min(1.0f, dt * 9.0f));
			}
		}
		DIR.fma(-DIR.dot(n), n);
		if (DIR.lengthSquared() < 1.0e-4f) {
			double yaw = Math.toRadians(p.yBodyRot);
			DIR.set((float) -Math.sin(yaw), 0.0f, (float) Math.cos(yaw));
			DIR.fma(-DIR.dot(n), n);
		}
		DIR.normalize();
		final Vector3f dir = new Vector3f(DIR);
		final Vector3f lat = new Vector3f(n).cross(dir).normalize();
		final float st = Math.clamp(speed / 3.0f, 0.0f, 1.0f);
		final float form = smooth((progress - 0.85f) / 0.15f);

		final Vector3f o = new Vector3f(ox, oy, oz);
		final int light = LightCoordsUtil.getLightCoords(mc.level, BlockPos.containing(pos.x, pos.y + 0.2, pos.z));

		final float[] items = new float[(N + 320) * STRIDE];
		int count = 0;

		final List<BlockBody.Cube> src = BlockBody.sourceCubes(mc);
		final double yawRad = Math.toRadians(p.yBodyRot);
		final float fx = (float) -Math.sin(yawRad);
		final float fz = (float) Math.cos(yawRad);
		final float lx0 = fz; // esquerda do jogador
		final float lz0 = -fx;
		final Quaternionf q = new Quaternionf();
		final Quaternionf q0 = new Quaternionf().rotationTo(0, 1, 0, n.x, n.y, n.z);
		final boolean air = mode == 0 && !p.onGround();
		final float breathe = 1.0f + 0.05f * (float) Math.sin(t * 2.6f);
		final Vector3f tg = new Vector3f();

		// ---- alvos da gosma (onde cada bloquinho quer estar) e mola
		final int steps = Math.max(1, (int) Math.ceil(dt / 0.012f));
		final float h = dt / steps;
		for (int i = 0; i < N; i++) {
			float rr = BR[i] * RADIUS * BSHAPE[i];
			float lx = (float) Math.cos(BA[i]) * rr * (1.0f + 0.28f * st);
			float lz = (float) Math.sin(BA[i]) * rr * (1.0f - 0.12f * st);
			float hTop = MOUND * (1.0f - BR[i] * BR[i]) * (1.0f - 0.15f * st) * breathe;
			float half = BS[i] * breathe;
			float lift = BL[i] * Math.max(0.0f, hTop - half) + 0.012f * (float) Math.sin(t * 4.0f + BP[i])
				// onda que percorre o corpo ao andar
				+ st * 0.018f * (float) Math.sin(t * 10.0f - lx * 16.0f + BP[i] * 0.2f);
			tg.set(o.x + dir.x * lx + lat.x * lz, o.y + dir.y * lx + lat.y * lz, o.z + dir.z * lx + lat.z * lz);
			tg.fma(half, n);
			// Pulando: a gosma inteira sobe junto (nao gruda no chao); estica para cima na subida e achata na queda.
			if (air) {
				tg.fma(Math.clamp(VEL.y, -8.0f, 8.0f) * 0.022f * (0.25f + BL[i]), n);
			}
			// molda no terreno (tronco, folhas, beiradas...)
			if (air) {
				pushOut(mc, bp, tg, n);
			} else {
				conform(mc, bp, tg, n, half, Math.max(0.0f, lift));
			}

			if (!simInit) {
				SPX[i] = tg.x;
				SPY[i] = tg.y;
				SPZ[i] = tg.z;
				SVX[i] = SVY[i] = SVZ[i] = 0.0f;
			} else {
				float k = 95.0f + 90.0f * BK[i];
				float c = 2.0f * (float) Math.sqrt(k) * 0.55f;
				for (int s = 0; s < steps; s++) {
					SVX[i] += ((float) (tg.x - SPX[i]) * k - SVX[i] * c) * h;
					SVY[i] += ((float) (tg.y - SPY[i]) * k - SVY[i] * c) * h;
					SVZ[i] += ((float) (tg.z - SPZ[i]) * k - SVZ[i] * c) * h;
					SPX[i] += SVX[i] * h;
					SPY[i] += SVY[i] * h;
					SPZ[i] += SVZ[i] * h;
				}
				double ex = tg.x - SPX[i];
				double ey = tg.y - SPY[i];
				double ez = tg.z - SPZ[i];
				if (ex * ex + ey * ey + ez * ez > 9.0) {
					SPX[i] = tg.x;
					SPY[i] = tg.y;
					SPZ[i] = tg.z;
					SVX[i] = SVY[i] = SVZ[i] = 0.0f;
				}
			}
			// o balanco nao pode enfiar o bloquinho dentro de blocos
			tg.set((float) SPX[i], (float) SPY[i], (float) SPZ[i]);
			if (solidAt(mc, bp, tg.x, tg.y, tg.z)) {
				pushOut(mc, bp, tg, n);
				SPX[i] = tg.x;
				SPY[i] = tg.y;
				SPZ[i] = tg.z;
				SVX[i] *= 0.5f;
				SVY[i] *= 0.5f;
				SVZ[i] *= 0.5f;
			}

			double bx = SPX[i];
			double by = SPY[i];
			double bz = SPZ[i];
			float curHalf = half * (1.0f + 0.25f * Math.min(1.0f, (float) Math.sqrt(
				SVX[i] * SVX[i] + SVY[i] * SVY[i] + SVZ[i] * SVZ[i]) * 0.35f));
			BlockBody.Cube c = src.get(i * src.size() / N);
			float u = c.u();
			float v = c.v();

			if (progress < 1.0f) {
				// da forma do corpo ate a gosma
				float delay = 0.7f * (c.cy() / 32.0f);
				float e = smooth(progress * 1.7f - delay);
				float s = WORLD_PX;
				double sx = pos.x + lx0 * c.cx() * s + fx * c.cz() * s;
				double sy = pos.y + c.cy() * s;
				double sz = pos.z + lz0 * c.cx() * s + fz * c.cz() * s;
				float ey = e * e;
				bx = sx + (bx - sx) * e;
				bz = sz + (bz - sz) * e;
				by = sy + (by - sy) * ey;
				curHalf = 0.075f + (curHalf - 0.075f) * e;
			}

			q.set(q0).rotateY(BY[i] + 0.15f * (float) Math.sin(t * 1.5f + BP[i]));
			put(items, count++, (float) (bx - cam.x), (float) (by - cam.y), (float) (bz - cam.z), curHalf, q, u, v);
		}
		simInit = true;

		// ---- maos
		if (form > 0.0f) {
			count = updateAndEmitHands(mc, bp, src, items, count, dt, t, cam, o, n, dir, lat, form, speed, mode);
		}

		final float[] draw = items;
		final int total = count;
		final int lightF = light;
		final Identifier skinTex = p.getSkin().body().texturePath();
		final Matrix4f m = new Matrix4f();
		final Quaternionf qd = new Quaternionf();
		ctx.submitNodeCollector().submitCustomGeometry(new PoseStack(), RenderTypes.entityCutout(skinTex), (pose, vc) -> {
			for (int i = 0; i < total; i++) {
				int o2 = i * STRIDE;
				qd.set(draw[o2 + 4], draw[o2 + 5], draw[o2 + 6], draw[o2 + 7]);
				m.identity().translate(draw[o2], draw[o2 + 1], draw[o2 + 2]).rotate(qd);
				float hh = draw[o2 + 3];
				BlockBody.drawBox(vc, m, hh, hh, hh, draw[o2 + 8], draw[o2 + 9], lightF);
			}
		});
	}

	// ----------------------------------------------------------------- cubo

	/** Celulas por aresta do cubo: 18 x 0,05 = 0,9: bloquinhos pequenos com espaco entre eles. */
	private static final int G = 18;
	/** Lado do cubo: um pouquinho menor que um bloco. */
	private static final float CUBE_SIZE = 0.9f;
	private static final int CELLS;
	private static final float[] CX, CY, CZ, CU, CV, CDELAY;
	private static float cubePhase = 0.0f;
	/** Sorteio fixo de qual bloquinho da skin colore cada celula do cubo. */
	private static final float[] CRAND = new float[G * G * G];
	/** Tremida, giro, escala e fase de cada bloquinho: igual ao corpo (separados e girados, nao colados). */
	private static final float[] CJX = new float[G * G * G];
	private static final float[] CJY = new float[G * G * G];
	private static final float[] CJZ = new float[G * G * G];
	private static final float[] CRX = new float[G * G * G];
	private static final float[] CRY = new float[G * G * G];
	private static final float[] CRZ = new float[G * G * G];
	private static final float[] CSC = new float[G * G * G];
	private static final float[] CPH = new float[G * G * G];

	static {
		int cnt = 0;
		float[] x = new float[G * G * G];
		float[] y = new float[G * G * G];
		float[] z = new float[G * G * G];
		float[] u = new float[G * G * G];
		float[] v = new float[G * G * G];
		for (int i = 0; i < G; i++) {
			for (int j = 0; j < G; j++) {
				for (int k = 0; k < G; k++) {
					if (i != 0 && i != G - 1 && j != 0 && j != G - 1 && k != 0 && k != G - 1) {
						continue;
					}
					// Cores como as do corpo: cada face do cubo estica uma face do tronco da skin
					// (frente/costas/lados/topo/base), em bloquinhos do mesmo tamanho dos do corpo.
					float a;
					float b;
					int u0;
					int v0;
					int fw;
					int fh;
					if (k == G - 1) { // frente (+Z)
						u0 = 20; v0 = 20; fw = 8; fh = 12;
						a = i; b = G - 1 - j;
					} else if (j == G - 1) { // topo
						u0 = 20; v0 = 16; fw = 8; fh = 4;
						a = i; b = k;
					} else if (k == 0) { // tras
						u0 = 32; v0 = 20; fw = 8; fh = 12;
						a = G - 1 - i; b = G - 1 - j;
					} else if (i == 0) { // lado direito do jogador (-X)
						u0 = 16; v0 = 20; fw = 4; fh = 12;
						a = k; b = G - 1 - j;
					} else if (i == G - 1) { // lado esquerdo do jogador (+X)
						u0 = 28; v0 = 20; fw = 4; fh = 12;
						a = G - 1 - k; b = G - 1 - j;
					} else { // base
						u0 = 28; v0 = 16; fw = 8; fh = 4;
						a = i; b = k;
					}
					float pu = u0 + Math.min(fw - 1, (int) (a / G * fw));
					float pv = v0 + Math.min(fh - 1, (int) (b / G * fh));
					x[cnt] = i - (G - 1) / 2.0f;
					y[cnt] = j + 0.5f;
					z[cnt] = k - (G - 1) / 2.0f;
					u[cnt] = (pu + 0.5f) / 64.0f;
					v[cnt] = (pv + 0.5f) / 64.0f;
					cnt++;
				}
			}
		}
		CELLS = cnt;
		CX = java.util.Arrays.copyOf(x, cnt);
		CY = java.util.Arrays.copyOf(y, cnt);
		CZ = java.util.Arrays.copyOf(z, cnt);
		CU = java.util.Arrays.copyOf(u, cnt);
		CV = java.util.Arrays.copyOf(v, cnt);
		CDELAY = new float[cnt];
		Random cr = new Random(4242L);
		for (int i = 0; i < CRAND.length; i++) {
			CRAND[i] = cr.nextFloat();
			CJX[i] = (cr.nextFloat() - 0.5f) * 0.4f;
			CJY[i] = (cr.nextFloat() - 0.5f) * 0.4f;
			CJZ[i] = (cr.nextFloat() - 0.5f) * 0.4f;
			CRX[i] = (cr.nextFloat() - 0.5f) * 2.0f * (float) Math.toRadians(32);
			CRY[i] = (cr.nextFloat() - 0.5f) * 2.0f * (float) Math.toRadians(32);
			CRZ[i] = (cr.nextFloat() - 0.5f) * 2.0f * (float) Math.toRadians(32);
			CSC[i] = 1.0f + cr.nextFloat() * 0.14f;
			CPH[i] = cr.nextFloat() * 6.2831855f;
		}
	}

	/** Desenha o cubo (bloquinhos com as cores da skin) e o derretimento do corpo ate ele. */
	private static void renderCube(LevelRenderContext ctx, Minecraft mc, LocalPlayer p, Vec3 pos, Vec3 cam,
			float dt, float t) {
		final float cs = CUBE_SIZE / G;
		final double yaw = Math.toRadians(p.yBodyRot);
		final float fx = (float) -Math.sin(yaw);
		final float fz = (float) Math.cos(yaw);
		final float lx0 = fz;
		final float lz0 = -fx;
		final List<BlockBody.Cube> src = BlockBody.sourceCubes(mc);

		float sp = (float) Math.hypot(VEL.x, VEL.z);
		cubePhase += sp * dt * 5.0f;
		float stretch = Math.clamp(VEL.y * 0.02f, -0.12f, 0.12f);
		final float sy = 1.0f + stretch;
		final float sxz = 1.0f - stretch * 0.5f;
		final float bob = p.onGround() ? Math.abs((float) Math.sin(cubePhase)) * 0.04f * Math.min(1.0f, sp / 2.0f) : 0.0f;

		final float[] items = new float[CELLS * STRIDE];
		final Quaternionf q = new Quaternionf().rotationY((float) -yaw);
		final Quaternionf qc = new Quaternionf();
		final Quaternionf qs = new Quaternionf();
		int count = 0;
		for (int c = 0; c < CELLS; c++) {
			float bobC = (float) Math.sin(t * 2.4f + CPH[c]) * 0.25f;
			float cx = (CX[c] + CJX[c]) * cs * sxz;
			float cy = (CY[c] + CJY[c] + bobC) * cs * sy + bob;
			float cz = (CZ[c] + CJZ[c]) * cs * sxz;
			double bx = pos.x + lx0 * cx + fx * cz;
			double by = pos.y + cy;
			double bz = pos.z + lz0 * cx + fz * cz;
			// menores que a celula da grade: sobra espaco entre os bloquinhos (como no barco)
			float half = cs * 0.5f * 0.82f * CSC[c];
			BlockBody.Cube sc = src.get(Math.min(src.size() - 1, (int) (CRAND[c] * src.size())));
			float u = CU[c];
			float v = CV[c];
			if (progress < 1.0f) {
				BlockBody.Cube s = sc;
				float e = smooth(progress * 1.7f - 0.7f * (s.cy() / 32.0f));
				double sx = pos.x + lx0 * s.cx() * WORLD_PX + fx * s.cz() * WORLD_PX;
				double sY = pos.y + s.cy() * WORLD_PX;
				double sz = pos.z + lz0 * s.cx() * WORLD_PX + fz * s.cz() * WORLD_PX;
				bx = sx + (bx - sx) * e;
				bz = sz + (bz - sz) * e;
				by = sY + (by - sY) * e * e;
				half = 0.075f + (half - 0.075f) * e;
				if (e < 0.45f) {
					u = s.u();
					v = s.v();
				}
			}
			qc.set(q).mul(qs.identity().rotateXYZ(CRX[c], CRY[c], CRZ[c]));
			put(items, count++, (float) (bx - cam.x), (float) (by - cam.y), (float) (bz - cam.z), half, qc, u, v);
		}

		final int total = count;
		final int light = LightCoordsUtil.getLightCoords(mc.level, BlockPos.containing(pos.x, pos.y + 0.4, pos.z));
		final Identifier skinTex = p.getSkin().body().texturePath();
		final Matrix4f m = new Matrix4f();
		final Quaternionf qd = new Quaternionf();
		ctx.submitNodeCollector().submitCustomGeometry(new PoseStack(), RenderTypes.entityCutout(skinTex), (pose, vc) -> {
			for (int i = 0; i < total; i++) {
				int o2 = i * STRIDE;
				qd.set(items[o2 + 4], items[o2 + 5], items[o2 + 6], items[o2 + 7]);
				m.identity().translate(items[o2], items[o2 + 1], items[o2 + 2]).rotate(qd);
				float hh = items[o2 + 3];
				BlockBody.drawBox(vc, m, hh, hh, hh, items[o2 + 8], items[o2 + 9], light);
			}
		});
	}

	// ----------------------------------------------------------------- maos

	private static final Vector3f TMP = new Vector3f();
	private static final Vector3f PT = new Vector3f();

	private static int updateAndEmitHands(Minecraft mc, BlockPos.MutableBlockPos bp, List<BlockBody.Cube> src,
			float[] items, int count, float dt, float t, Vec3 cam, Vector3f o, Vector3f n, Vector3f dir,
			Vector3f lat, float form, float spd, int mode) {
		boolean moving = spd > 0.5f;

		// trocou de superficie (chao -> parede -> teto): todos soltam e plantam de novo
		if (mode != lastMode) {
			for (Hand H : HANDS) {
				if (H.state != IDLE) {
					H.state = RETRACTING;
				}
			}
			lastMode = mode;
		}

		int busy = 0;
		boolean extending = false;
		boolean retracting = false;
		float minRem = Float.MAX_VALUE;
		for (Hand H : HANDS) {
			switch (H.state) {
				case EXTENDING -> {
					extending = true;
					busy++;
				}
				case PLANTED -> {
					busy++;
					minRem = Math.min(minRem, remaining(H, o, dir));
				}
				case RETRACTING -> retracting = true;
				default -> {}
			}
		}

		for (Hand H : HANDS) {
			switch (H.state) {
				case EXTENDING -> {
					H.ext += dt / EXTEND_TIME;
					if (H.ext >= 1.0f) {
						H.ext = 1.0f;
						H.state = PLANTED;
						H.planted = 0.0f;
					}
				}
				case PLANTED -> {
					H.planted += dt;
					float dx = (float) (H.ax - o.x);
					float dy = (float) (H.ay - o.y);
					float dz = (float) (H.az - o.z);
					float far = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
					boolean release;
					if (mode == 2) {
						// no teto: solta quando o apoio ficou longe do lugar dele em volta do corpo
						float ex = (float) (o.x + lat.x * H.slotX * 0.42f + dir.x * (H.slotY * 0.42f + (moving ? 0.3f : 0.0f)) - H.ax);
						float ey = (float) (o.y + lat.y * H.slotX * 0.42f + dir.y * (H.slotY * 0.42f + (moving ? 0.3f : 0.0f)) - H.ay);
						float ez = (float) (o.z + lat.z * H.slotX * 0.42f + dir.z * (H.slotY * 0.42f + (moving ? 0.3f : 0.0f)) - H.az);
						release = !extending && !retracting && ex * ex + ey * ey + ez * ez > 0.62f * 0.62f;
					} else {
						release = (moving && remaining(H, o, dir) < 0.30f) || (!moving && H.planted > 0.45f)
							|| far > REACH * 1.6f;
					}
					if (release) {
						H.state = RETRACTING;
					}
				}
				case RETRACTING -> {
					H.ext -= dt / RETRACT_TIME;
					if (H.ext <= 0.0f) {
						H.ext = 0.0f;
						H.state = IDLE;
					}
				}
				default -> {}
			}
		}

		// criar tentaculos novos
		if (mode == 2) {
			if (!extending) {
				for (Hand H : HANDS) {
					if (H.state == IDLE) {
						startHand(mc, bp, H, o, n, dir, lat, mode, moving);
						break; // um de cada vez
					}
				}
			}
		} else if (moving && !extending && busy < 3 && (busy == 0 || minRem < REACH * 0.62f)) {
			for (Hand H : HANDS) {
				if (H.state == IDLE) {
					lastSide = -lastSide;
					H.side = lastSide;
					startHand(mc, bp, H, o, n, dir, lat, mode, moving);
					break;
				}
			}
		}

		// cores: bracos da skin
		int[] arm = new int[16];
		int na = 0;
		for (int i = 0; i < src.size() && na < arm.length; i += 7) {
			BlockBody.Cube c = src.get(i);
			if (Math.abs(c.cx()) >= 4.0f && c.cy() >= 12.0f && c.cy() <= 24.0f) {
				arm[na++] = i;
			}
		}

		final Quaternionf q = new Quaternionf();
		final float follow = Math.min(1.0f, dt * 28.0f);
		for (int h = 0; h < HANDS.length; h++) {
			Hand H = HANDS[h];
			if (H.ext <= 0.001f) {
				java.util.Arrays.fill(H.alive, false);
				continue;
			}
			float ease = H.state == RETRACTING ? H.ext * H.ext : 1.0f - (1.0f - H.ext) * (1.0f - H.ext);
			ease *= form;
			float settle = H.state == PLANTED ? smooth(H.planted / 0.12f) : 0.0f;

			// raiz: na borda da gosma, do lado de onde o tentaculo sai
			float sideOff = mode == 2 ? 0.0f : H.side * 0.12f;
			float rx = o.x + n.x * 0.12f + dir.x * 0.16f + lat.x * sideOff;
			float ry = o.y + n.y * 0.12f + dir.y * 0.16f + lat.y * sideOff;
			float rz = o.z + n.z * 0.12f + dir.z * 0.16f + lat.z * sideOff;
			float ax = (float) H.ax - n.x * 0.0f;
			float ay = (float) H.ay;
			float az = (float) H.az;
			// o ponto de apoio fica um pouco acima da superficie
			ax += n.x * 0.03f;
			ay += n.y * 0.03f;
			az += n.z * 0.03f;
			float dx = ax - rx;
			float dy = ay - ry;
			float dz = az - rz;
			float lenFull = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (lenFull < 0.08f) {
				continue;
			}
			int segs = Math.min(SEGS, Math.max(3, (int) Math.ceil(lenFull / 0.06f)));
			float arc = lenFull * (0.32f * (1.0f - settle) + 0.05f * settle);
			float prevX = rx;
			float prevY = ry;
			float prevZ = rz;
			for (int s = 0; s <= SEGS; s++) {
				if (s > segs) {
					H.alive[s] = false;
					continue;
				}
				float u = s / (float) segs;
				// o bloquinho s so existe depois que a ponta ja passou por ele: o tentaculo e feito na hora
				float grow = Math.clamp((ease - u) * lenFull / 0.10f, 0.0f, 1.0f);
				if (grow <= 0.0f) {
					H.alive[s] = false;
					continue;
				}
				float bend = (float) Math.sin(Math.PI * u);
				float wob = (float) Math.sin(t * 11.0f + u * 7.0f + h * 3.0f) * 0.03f * (1.0f - settle) * bend;
				PT.set(rx + dx * u + n.x * arc * bend + lat.x * wob,
					ry + dy * u + n.y * arc * bend + lat.y * wob,
					rz + dz * u + n.z * arc * bend + lat.z * wob);
				pushOut(mc, bp, PT, n); // o tentaculo nao entra no terreno
				if (!H.alive[s]) {
					H.alive[s] = true;
					H.px[s] = PT.x;
					H.py[s] = PT.y;
					H.pz[s] = PT.z;
				} else {
					// escorre atras do caminho (mola): fluido, nao rigido
					H.px[s] += (PT.x - H.px[s]) * follow;
					H.py[s] += (PT.y - H.py[s]) * follow;
					H.pz[s] += (PT.z - H.pz[s]) * follow;
				}
				float half = (HALF_BASE + (HALF_TIP - HALF_BASE) * u) * (0.35f + 0.65f * grow);
				TMP.set((float) H.px[s] - prevX, (float) H.py[s] - prevY, (float) H.pz[s] - prevZ);
				if (TMP.lengthSquared() < 1.0e-6f) {
					TMP.set(dir);
				}
				TMP.normalize();
				q.rotationTo(0, 1, 0, TMP.x, TMP.y, TMP.z).rotateY(s * 0.9f);
				BlockBody.Cube c = src.get(na > 0 ? arm[(s + h * 5) % na] : 0);
				put(items, count++, (float) (H.px[s] - cam.x), (float) (H.py[s] - cam.y), (float) (H.pz[s] - cam.z),
					half, q, c.u(), c.v());
				prevX = (float) H.px[s];
				prevY = (float) H.py[s];
				prevZ = (float) H.pz[s];
				if (count >= items.length / STRIDE - 12) {
					return count;
				}
			}

			// dedos: crescem quando a ponta se apoia
			if (settle > 0.02f) {
				float tx = ax;
				float ty = ay;
				float tz = az;
				float spread = 0.25f + 0.75f * settle;
				for (int f = 0; f < 5; f++) {
					float ang = (f - 2) * 0.55f * spread;
					float ca = (float) Math.cos(ang);
					float sa = (float) Math.sin(ang);
					float fdx = dir.x * ca + lat.x * sa;
					float fdy = dir.y * ca + lat.y * sa;
					float fdz = dir.z * ca + lat.z * sa;
					for (int k = 1; k <= 2; k++) {
						float reach = 0.05f * k * settle;
						PT.set(tx + fdx * reach, ty + fdy * reach, tz + fdz * reach);
						pushOut(mc, bp, PT, n);
						q.rotationTo(0, 1, 0, n.x, n.y, n.z).rotateY(f * 1.1f + k);
						BlockBody.Cube c = src.get(na > 0 ? arm[(f * 3 + k + h) % na] : 0);
						put(items, count++, (float) (PT.x - cam.x), (float) (PT.y - cam.y), (float) (PT.z - cam.z),
							(0.027f - 0.005f * k) * settle, q, c.u(), c.v());
					}
				}
			}
		}
		return count;
	}

	/** Quanto falta para o corpo chegar na mao (ao longo do movimento). */
	private static float remaining(Hand h, Vector3f o, Vector3f dir) {
		return (float) ((h.ax - o.x) * dir.x + (h.ay - o.y) * dir.y + (h.az - o.z) * dir.z);
	}

	private static void startHand(Minecraft mc, BlockPos.MutableBlockPos bp, Hand H, Vector3f o, Vector3f n,
			Vector3f dir, Vector3f lat, int mode, boolean moving) {
		double ax;
		double ay;
		double az;
		if (mode == 2) {
			// teto: 4 apoios em volta do corpo (um pouco a frente quando anda)
			float f = H.slotY * 0.42f + (moving ? 0.3f : 0.0f);
			float l = H.slotX * 0.42f;
			ax = o.x + dir.x * f + lat.x * l;
			ay = o.y + dir.y * f + lat.y * l;
			az = o.z + dir.z * f + lat.z * l;
		} else {
			ax = o.x + dir.x * REACH + lat.x * H.side * 0.28f;
			ay = o.y + dir.y * REACH + lat.y * H.side * 0.28f;
			az = o.z + dir.z * REACH + lat.z * H.side * 0.28f;
		}
		if (mode == 0) {
			// no chao: a ponta pousa na superficie do bloco la na frente
			double gy = BlockBody.groundHeight(mc, bp, ax, o.y + 0.6, az);
			ay = Math.min(gy, o.y + 1.2);
		} else {
			// parede ou teto: cola no que estiver atras (tronco, folhas, laje...)
			Vector3f a = new Vector3f((float) ax, (float) ay, (float) az);
			conform(mc, bp, a, n, 0.0f, 0.0f);
			ax = a.x;
			ay = a.y;
			az = a.z;
		}
		H.ax = ax;
		H.ay = ay;
		H.az = az;
		H.ext = 0.0f;
		H.planted = 0.0f;
		H.state = EXTENDING;
		java.util.Arrays.fill(H.alive, false);
	}
}
