package com.example.client;

import com.example.client.BlockBody.Cube;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import java.util.Random;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Bloquinhos soltos no mundo, com fisica de verdade: cada bloquinho do corpo vira {@link #K} pecas pequenas
 * que caem, quicam, rolam pelo chao e param. Tudo que esta solto no chao (ao transformar, ao voltar ao normal,
 * na queda e na morte) usa isto, e e desenhado direto no mundo (aparece ate em primeira pessoa).
 *
 * Cada bloquinho do corpo tem um "ciclo de vida" agendado por tempo:
 * preso ao corpo -> (quebra) -> solto no chao -> (volta) -> voando de volta -> preso ao corpo,
 * ou solto -> (some aos poucos) -> sumiu.
 */
final class LooseCubes {
	/** Pecas pequenas por bloquinho do corpo (mais pecas = mais bloquinhos no chao). */
	static final int K = 4;

	static final int ATTACHED = 0;
	static final int LOOSE = 1;
	static final int RETURNING = 2;
	static final int GONE = 3;

	/** Tempo (s) do voo de volta ao corpo, e de sumir aos poucos. */
	static final float FLIGHT = 0.5f;
	private static final float FADE = 1.0f;
	/** Distancia maxima (blocos) para os bloquinhos soltos serem puxados ate o jogador ao transformar. */
	static final float PULL_RANGE = 20.0f;
	/** A que distancia do jogador (em blocos) os bloquinhos novos aparecem ao transformar. */
	private static final double SPAWN_MIN = 1.5;
	private static final double SPAWN_MAX = 3.5;

	private static final float GRAVITY = 26.0f;
	private static final float BOUNCE = 0.38f;
	private static final float FRICTION = 3.5f;
	private static final float AIR_DRAG = 0.25f;
	/** Tamanho de cada peca solta, em pixels da skin (vezes a escala do bloquinho). */
	static final float PIECE_PX = 1.15f;
	/** Pixel da skin em blocos, na escala do jogador (0,9375). */
	private static final float WORLD_PX = (1.0f / 16.0f) * 0.9375f;

	private static final int MODE_FALL = 0;
	private static final int MODE_SHATTER = 1;
	private static final int MODE_DEATH = 2;
	private static final int MODE_BLAST = 3;
	private static final int MODE_FLOAT = 4;

	private static final Random RNG = new Random();

	private static List<Cube> list = null;
	private static int n = 0;
	private static Identifier tex = null;
	private static long lastNanos = 0L;

	// Por bloquinho do corpo (nanosegundos; 0 = nao agendado).
	private static long[] looseSince = new long[0];
	private static long[] returnAt = new long[0];
	private static long[] breakAt = new long[0];
	private static long[] fadeAt = new long[0];
	private static boolean[] flightRec = new boolean[0];
	private static float[] flightDur = new float[0];
	private static boolean[] fresh = new boolean[0];
	private static boolean[] gone = new boolean[0];
	private static boolean[] hit = new boolean[0];
	private static boolean[] floating = new boolean[0];
	private static double blastX, blastY, blastZ;
	private static float[] breakSev = new float[0];
	private static int[] breakMode = new int[0];
	private static int[] light = new int[0];

	// Por peca (indice = bloquinho * K + peca).
	private static double[] px = new double[0];
	private static double[] py = new double[0];
	private static double[] pz = new double[0];
	private static double[] gy = new double[0];
	private static double[] fx = new double[0];
	private static double[] fy = new double[0];
	private static double[] fz = new double[0];
	private static float[] vx = new float[0];
	private static float[] vy = new float[0];
	private static float[] vz = new float[0];
	private static float[] wx = new float[0];
	private static float[] wy = new float[0];
	private static float[] wz = new float[0];
	private static float[] qx = new float[0];
	private static float[] qy = new float[0];
	private static float[] qz = new float[0];
	private static float[] qw = new float[0];
	private static int[] cellX = new int[0];
	private static int[] cellZ = new int[0];
	private static boolean[] sleeping = new boolean[0];

	private LooseCubes() {}

	// ------------------------------------------------------------- consultas

	static int state(List<Cube> cubes, int i, long now) {
		if (cubes != list || i >= n) {
			return ATTACHED;
		}
		if (gone[i]) {
			return GONE;
		}
		if (looseSince[i] == 0L) {
			return ATTACHED;
		}
		if (flightRec[i] && now >= returnAt[i]) {
			return RETURNING;
		}
		return LOOSE;
	}

	/** Progresso (0 a 1) do voo de volta do bloquinho i. */
	static float flightU(int i, long now) {
		return Math.clamp((now - returnAt[i]) / (flightDur[i] * 1.0e9f), 0.0f, 1.0f);
	}

	/** O bloquinho acabou de aparecer (veio de longe) e esta voando para o corpo? */
	/** O bloquinho foi atingido pela ultima queda/explosao (estourou do corpo)? */
	static boolean wasHit(int i) {
		return i < n && hit[i];
	}

	static boolean fresh(int i) {
		return fresh[i];
	}

	static double startX(int p) {
		return fx[p];
	}

	static double startY(int p) {
		return fy[p];
	}

	static double startZ(int p) {
		return fz[p];
	}

	static void orientation(int p, Quaternionf dest) {
		dest.set(qx[p], qy[p], qz[p], qw[p]);
	}

	// -------------------------------------------------------- inicio de cada situacao

	private static void ensure(List<Cube> cubes) {
		if (cubes == list) {
			return;
		}
		list = cubes;
		n = cubes.size();
		looseSince = new long[n];
		returnAt = new long[n];
		breakAt = new long[n];
		fadeAt = new long[n];
		flightRec = new boolean[n];
		flightDur = new float[n];
		fresh = new boolean[n];
		java.util.Arrays.fill(flightDur, FLIGHT);
		gone = new boolean[n];
		hit = new boolean[n];
		floating = new boolean[n];
		breakSev = new float[n];
		breakMode = new int[n];
		light = new int[n];
		int total = n * K;
		px = new double[total];
		py = new double[total];
		pz = new double[total];
		gy = new double[total];
		fx = new double[total];
		fy = new double[total];
		fz = new double[total];
		vx = new float[total];
		vy = new float[total];
		vz = new float[total];
		wx = new float[total];
		wy = new float[total];
		wz = new float[total];
		qx = new float[total];
		qy = new float[total];
		qz = new float[total];
		qw = new float[total];
		cellX = new int[total];
		cellZ = new int[total];
		sleeping = new boolean[total];
	}

	/**
	 * Ao transformar: os bloquinhos que ja estao soltos no chao (de uma morte ou de uma destransformacao),
	 * se estiverem a ate {@link #PULL_RANGE} blocos, sao puxados ate o jogador. Os que nao existem ou estao
	 * longe demais (onde o jogador nem ve) saem do chao no pe do jogador, de dentro da terra.
	 */
	static void ring(Minecraft mc, List<Cube> cubes) {
		if (mc.player == null || mc.level == null) {
			return;
		}
		ensure(cubes);
		tex = mc.player.getSkin().body().texturePath();
		long now = System.nanoTime();
		double ax = mc.player.getX();
		double ay = mc.player.getY();
		double az = mc.player.getZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int i = 0; i < n; i++) {
			unfloat(i);
			Cube c = cubes.get(i);
			long backAt = now + (long) ((0.3f + c.delay() * 1.6f) * 1.0e9f);

			// Ja esta solto por perto? Entao e puxado para o jogador.
			if (looseSince[i] != 0L && !gone[i] && !flightRec[i] && !fresh[i]) {
				int p0 = i * K;
				double dist = Math.sqrt((px[p0] - ax) * (px[p0] - ax) + (py[p0] - ay) * (py[p0] - ay)
					+ (pz[p0] - az) * (pz[p0] - az));
				if (dist <= PULL_RANGE) {
					breakAt[i] = 0L;
					fadeAt[i] = 0L;
					returnAt[i] = backAt;
					flightDur[i] = Math.clamp(FLIGHT + 0.03f * (float) dist, FLIGHT, 1.1f);
					continue;
				}
			}

			// Senao: o bloquinho aparece num ponto qualquer em volta do jogador (todos os lados) e voa ate o corpo.
			looseSince[i] = now;
			gone[i] = false;
			flightRec[i] = false;
			fresh[i] = true;
			breakAt[i] = 0L;
			fadeAt[i] = 0L;
			// Vao aparecendo conforme a transformacao avanca (de baixo para cima).
			returnAt[i] = now + (long) ((c.delay() * 1.6f + RNG.nextFloat() * 0.15f) * 1.0e9f);
			flightDur[i] = 0.7f + RNG.nextFloat() * 0.2f;
			double angle = RNG.nextDouble() * Math.PI * 2.0;
			double radius = SPAWN_MIN + RNG.nextDouble() * (SPAWN_MAX - SPAWN_MIN);
			double height = 0.3 + RNG.nextDouble() * 2.0;
			double sx = ax + Math.cos(angle) * radius;
			double sy = ay + height;
			double sz = az + Math.sin(angle) * radius;
			for (int j = 0; j < K; j++) {
				int p = i * K + j;
				place(p, sx + (RNG.nextFloat() - 0.5f) * 0.4f, sy + (RNG.nextFloat() - 0.5f) * 0.4f,
					sz + (RNG.nextFloat() - 0.5f) * 0.4f, ay);
				vx[p] = 0.0f;
				vy[p] = 0.0f;
				vz[p] = 0.0f;
				sleeping[p] = true; // nao cai: so aparece e voa
			}
		}
	}


	/** Ao voltar ao normal: os bloquinhos se soltam do corpo, de cima para baixo, caem, rolam e depois somem. */
	static void fall(Minecraft mc, List<Cube> cubes) {
		if (mc.player == null) {
			return;
		}
		ensure(cubes);
		tex = mc.player.getSkin().body().texturePath();
		long now = System.nanoTime();
		for (int i = 0; i < n; i++) {
			unfloat(i);
			Cube c = cubes.get(i);
			if (fresh[i] && !flightRec[i]) { // ainda nem tinha aparecido
				gone[i] = true;
				fresh[i] = false;
				continue;
			}
			fresh[i] = false;
			if (looseSince[i] != 0L && !flightRec[i]) {
				fadeAt[i] = now + (long) (3.0e9f + RNG.nextFloat() * 1.0e9f); // ja esta no chao: some em breve
				returnAt[i] = 0L;
			} else {
				breakAt[i] = now + (long) ((0.38f - c.delay()) * 1.5f * 1.0e9f); // a cabeca solta primeiro
				breakMode[i] = MODE_FALL;
				breakSev[i] = 0.0f;
				fadeAt[i] = breakAt[i] + (long) (4.0e9f + RNG.nextFloat() * 1.0e9f);
				returnAt[i] = 0L;
				flightRec[i] = false;
			}
		}
	}

	/** Na morte: tudo que esta no corpo estoura de uma vez e fica espalhado por {@code seconds} segundos. */
	static void death(Minecraft mc, List<Cube> cubes, float seconds) {
		if (mc.player == null) {
			return;
		}
		ensure(cubes);
		tex = mc.player.getSkin().body().texturePath();
		long now = System.nanoTime();
		for (int i = 0; i < n; i++) {
			unfloat(i);
			if (looseSince[i] == 0L || flightRec[i]) {
			if (fresh[i] && !flightRec[i]) { // ainda nem tinha aparecido
				gone[i] = true;
				fresh[i] = false;
				continue;
			}
			fresh[i] = false;
				breakAt[i] = now;
				breakMode[i] = MODE_DEATH;
				breakSev[i] = 0.8f;
			}
			returnAt[i] = 0L;
			flightRec[i] = false;
			fadeAt[i] = now + (long) ((seconds - FADE) * 1.0e9f);
		}
	}

	/**
	 * Na queda: os bloquinhos de baixo (ate affectY) estouram, voam e rolam; depois de {@code hold} segundos
	 * voltam para o corpo, de baixo para cima, durante {@code span} segundos.
	 */
	static void shatter(Minecraft mc, List<Cube> cubes, float severity, float affectY, float hold, float span) {
		if (mc.player == null) {
			return;
		}
		ensure(cubes);
		tex = mc.player.getSkin().body().texturePath();
		long now = System.nanoTime();
		java.util.Arrays.fill(hit, false);
		for (int i = 0; i < n; i++) {
			Cube c = cubes.get(i);
			if (looseSince[i] != 0L || !BlockBody.shatterAffected(c, affectY)) {
				continue;
			}
			hit[i] = true;
			breakAt[i] = now + (long) (RNG.nextFloat() * 0.05f * 1.0e9f);
			breakMode[i] = MODE_SHATTER;
			flightDur[i] = FLIGHT;
			breakSev[i] = severity;
			float order = Math.min(c.cy() / affectY, 1.0f);
			returnAt[i] = now + (long) ((hold + order * span + c.phase() / 6.2831855f * 0.05f) * 1.0e9f);
		}
	}

	/**
	 * Explosao perto do corpo: os bloquinhos do lado que recebeu o impacto (a parte mais perto do centro,
	 * mais larga quanto maior o dano) estouram para longe do centro; depois voltam de baixo para cima.
	 * Devolve ate que altura (pixels) o corpo de baixo (pernas) foi destruido; -1 = nenhum atingido.
	 */
	static float blast(Minecraft mc, List<Cube> cubes, Vec3 center, float severity, float hold, float span) {
		if (mc.player == null) {
			return -1.0f;
		}
		ensure(cubes);
		tex = mc.player.getSkin().body().texturePath();
		double ax = mc.player.getX();
		double ay = mc.player.getY();
		double az = mc.player.getZ();
		Matrix4f rot = new Matrix4f().rotationY((float) Math.toRadians(-mc.player.yBodyRot));
		Vector3f v = new Vector3f();
		double[] dist = new double[n];
		double dmin = Double.MAX_VALUE;
		for (int i = 0; i < n; i++) {
			Cube c = cubes.get(i);
			rot.transformPosition(c.cx(), c.cy(), c.cz(), v);
			double dx = ax + v.x * WORLD_PX - center.x;
			double dy = ay + v.y * WORLD_PX - center.y;
			double dz = az + v.z * WORLD_PX - center.z;
			dist[i] = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (looseSince[i] == 0L) {
				dmin = Math.min(dmin, dist[i]);
			}
		}
		if (dmin == Double.MAX_VALUE) {
			return -1.0f;
		}
		double band = 0.3 + 1.6 * severity;
		blastX = center.x;
		blastY = center.y;
		blastZ = center.z;
		java.util.Arrays.fill(hit, false);
		int count = 0;
		for (int i = 0; i < n; i++) {
			if (looseSince[i] != 0L || dist[i] > dmin + band) {
				continue;
			}
			hit[i] = true;
			count++;
		}
		if (count == 0) {
			return -1.0f;
		}
		// Altura ate onde as pernas/corpo de baixo foram destruidos (>= 80% dos bloquinhos abaixo dela).
		float sinkY = 0.0f;
		for (int y = 2; y <= 24; y++) {
			int below = 0;
			int broken = 0;
			for (int i = 0; i < n; i++) {
				if (cubes.get(i).cy() < y) {
					below++;
					if (hit[i]) {
						broken++;
					}
				}
			}
			if (below > 0 && broken >= 0.8f * below) {
				sinkY = y;
			}
		}
		long now = System.nanoTime();
		float orderScale = Math.max(sinkY, 6.0f);
		for (int i = 0; i < n; i++) {
			if (!hit[i]) {
				continue;
			}
			Cube c = cubes.get(i);
			float closeness = Math.clamp(1.0f - (float) ((dist[i] - dmin) / (band + 0.01)), 0.3f, 1.0f);
			breakAt[i] = now + (long) (RNG.nextFloat() * 0.06f * 1.0e9f);
			breakMode[i] = MODE_BLAST;
			flightDur[i] = FLIGHT;
			breakSev[i] = severity * closeness;
			float order = Math.min(c.cy() / orderScale, 1.0f);
			returnAt[i] = now + (long) ((hold + order * span + c.phase() / 6.2831855f * 0.05f) * 1.0e9f);
		}
		return sinkY;
	}

	/** Passando por cerca/grade: o corpo todo se desfaz em bloquinhos que ficam soltos ate {@link #reassemble}. */
	static void dissolve(Minecraft mc, List<Cube> cubes) {
		if (mc.player == null) {
			return;
		}
		ensure(cubes);
		assignRibbons(cubes);
		trail.clear();
		double yaw = Math.toRadians(mc.player.yBodyRot);
		dirX = (float) -Math.sin(yaw);
		dirZ = (float) Math.cos(yaw);
		tex = mc.player.getSkin().body().texturePath();
		long now = System.nanoTime();
		java.util.Arrays.fill(hit, false);
		for (int i = 0; i < n; i++) {
			if (looseSince[i] != 0L) {
				continue;
			}
			hit[i] = true;
			breakAt[i] = now + (long) (RNG.nextFloat() * 0.12f * 1.0e9f);
			breakMode[i] = MODE_FLOAT;
			floating[i] = true;
			flightDur[i] = FLIGHT;
			breakSev[i] = 0.1f;
			returnAt[i] = now + 120_000_000_000L; // so volta quando mandarem
		}
	}

	/** Atravessou: os bloquinhos soltos voam de volta ao corpo (de baixo para cima) em {@code span} segundos. */
	static void reassemble(List<Cube> cubes, float span) {
		if (cubes != list) {
			return;
		}
		long now = System.nanoTime();
		for (int i = 0; i < n; i++) {
			if (!hit[i] || gone[i] || fresh[i] || flightRec[i]) {
				continue;
			}
			if (looseSince[i] == 0L) { // ainda nem tinha soltado: fica no corpo
				breakAt[i] = 0L;
				returnAt[i] = 0L;
				continue;
			}
			floating[i] = false;
			float order = Math.min(cubes.get(i).cy() / 32.0f, 1.0f);
			returnAt[i] = now + (long) ((order * span + RNG.nextFloat() * 0.1f) * 1.0e9f);
		}
	}

	// ---------------------------------------------------------------- simulacao

	/** Quebra o bloquinho i em K pecas na posicao dele no corpo (aproximada pela pose parada do jogador). */
	private static void spawnBreak(Minecraft mc, int i) {
		Cube c = list.get(i);
		double ax = mc.player.getX();
		double ay = mc.player.getY();
		double az = mc.player.getZ();
		Matrix4f rot = new Matrix4f().rotationY((float) Math.toRadians(-mc.player.yBodyRot));
		Vector3f v = new Vector3f();
		rot.transformPosition(c.cx(), c.cy(), c.cz(), v);
		double bx = ax + v.x * WORLD_PX;
		double by = ay + v.y * WORLD_PX;
		double bz = az + v.z * WORLD_PX;

		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		float sev = breakSev[i];
		int mode = breakMode[i];
		for (int j = 0; j < K; j++) {
			int p = i * K + j;
			double x = bx + (RNG.nextFloat() - 0.5f) * 1.6f * WORLD_PX;
			double y = by + (RNG.nextFloat() - 0.5f) * 1.6f * WORLD_PX;
			double z = bz + (RNG.nextFloat() - 0.5f) * 1.6f * WORLD_PX;
			double ground = BlockBody.groundHeight(mc, pos, x, y + 0.5, z);
			place(p, x, y, z, ground);

			if (mode == MODE_FLOAT) { // fica flutuando onde esta, sem cair
				vx[p] = 0.0f;
				vy[p] = 0.0f;
				vz[p] = 0.0f;
				randomSpin(p, 1.5f);
				if (j == 0) {
					pos.set(Math.floor(x), Math.floor(ground + 0.5), Math.floor(z));
					light[i] = LightCoordsUtil.getLightCoords(mc.level, pos);
				}
				continue;
			}
			if (mode == MODE_BLAST) { // para longe do centro da explosao
				double ddx = x - blastX;
				double ddy = y - blastY;
				double ddz = z - blastZ;
				double len = Math.max(Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz), 1.0e-3);
				float sp = (2.5f + 8.0f * sev) * (0.4f + 0.6f * RNG.nextFloat());
				vx[p] = (float) (ddx / len) * sp;
				vz[p] = (float) (ddz / len) * sp;
				vy[p] = (float) (ddy / len) * sp * 0.6f + (1.5f + 5.0f * sev) * (0.3f + 0.7f * RNG.nextFloat());
				randomSpin(p, 12.0f);
				if (j == 0) {
					pos.set(Math.floor(x), Math.floor(ground + 0.5), Math.floor(z));
					light[i] = LightCoordsUtil.getLightCoords(mc.level, pos);
				}
				continue;
			}
			double angle = Math.atan2(c.gz(), c.gx()) + (RNG.nextFloat() - 0.5f) * 1.2f;
			float h;
			float up;
			switch (mode) {
				case MODE_SHATTER -> {
					h = (1.2f + 5.0f * sev) * (0.35f + 0.65f * RNG.nextFloat());
					up = (2.0f + 4.5f * sev) * (0.3f + 0.7f * RNG.nextFloat());
				}
				case MODE_DEATH -> {
					h = (1.0f + 3.5f * sev) * (0.3f + 0.7f * RNG.nextFloat());
					up = (1.5f + 3.0f * sev) * (0.3f + 0.7f * RNG.nextFloat());
				}
				default -> {
					h = 0.3f + 1.0f * RNG.nextFloat();
					up = RNG.nextFloat() * 1.2f;
				}
			}
			vx[p] = (float) Math.cos(angle) * h;
			vz[p] = (float) Math.sin(angle) * h;
			vy[p] = up;
			randomSpin(p, 10.0f);
			if (j == 0) {
				pos.set(Math.floor(x), Math.floor(ground + 0.5), Math.floor(z));
				light[i] = LightCoordsUtil.getLightCoords(mc.level, pos);
			}
		}
	}

	private static void place(int p, double x, double y, double z, double ground) {
		px[p] = x;
		py[p] = y;
		pz[p] = z;
		gy[p] = ground;
		cellX[p] = (int) Math.floor(x);
		cellZ[p] = (int) Math.floor(z);
		sleeping[p] = false;
		Quaternionf q = new Quaternionf().rotationXYZ(
			RNG.nextFloat() * 6.2831855f, RNG.nextFloat() * 6.2831855f, RNG.nextFloat() * 6.2831855f);
		qx[p] = q.x;
		qy[p] = q.y;
		qz[p] = q.z;
		qw[p] = q.w;
	}

	private static void randomSpin(int p, float amount) {
		wx[p] = (RNG.nextFloat() - 0.5f) * 2.0f * amount;
		wy[p] = (RNG.nextFloat() - 0.5f) * 2.0f * amount;
		wz[p] = (RNG.nextFloat() - 0.5f) * 2.0f * amount;
	}

	/** Agenda e fisica; chamado uma vez por quadro. */
	static void update(Minecraft mc) {
		if (list == null || mc.level == null) {
			return;
		}
		long now = System.nanoTime();
		float dt = lastNanos == 0L ? 0.0f : Math.min((now - lastNanos) / 1.0e9f, 0.05f);
		lastNanos = now;

		updateDir(mc);
		updateTrail(mc);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		Quaternionf q = new Quaternionf();
		Quaternionf dq = new Quaternionf();
		for (int i = 0; i < n; i++) {
			if (gone[i]) {
				continue;
			}
			if (looseSince[i] == 0L) {
				if (breakAt[i] != 0L && now >= breakAt[i] && mc.player != null) {
					spawnBreak(mc, i);
					looseSince[i] = now;
					breakAt[i] = 0L;
				}
				continue;
			}
			if (returnAt[i] != 0L && !flightRec[i] && now >= returnAt[i]) {
				for (int j = 0; j < K; j++) {
					int p = i * K + j;
					fx[p] = px[p];
					fy[p] = py[p];
					fz[p] = pz[p];
				}
				flightRec[i] = true;
			}
			if (flightRec[i]) {
				if (now >= returnAt[i] + (long) (flightDur[i] * 1.0e9f)) { // chegou: volta a fazer parte do corpo
					looseSince[i] = 0L;
					returnAt[i] = 0L;
					flightRec[i] = false;
					fresh[i] = false;
				}
				continue;
			}
			if (fresh[i]) {
				continue; // ainda nao apareceu: espera a hora de aparecer
			}
			if (fadeAt[i] != 0L && now >= fadeAt[i] + (long) (FADE * 1.0e9f)) {
				gone[i] = true;
				continue;
			}
			if (floating[i]) {
				if (fadeAt[i] != 0L || mc.player == null) {
					unfloat(i);
				} else {
					floatStep(mc, i, dt, now);
					continue;
				}
			}
			if (dt > 0.0f) {
				float r = 0.5f * PIECE_PX * list.get(i).scale() * WORLD_PX;
				for (int j = 0; j < K; j++) {
					stepPiece(mc, pos, q, dq, i * K + j, dt, r);
				}
			}
		}
	}

	private static void unfloat(int i) {
		if (floating[i]) {
			floating[i] = false;
			for (int j = 0; j < K; j++) {
				sleeping[i * K + j] = false;
			}
		}
	}

	/** Direcao (horizontal) para onde o jogador esta indo; as fitas ficam para tras dela. */
	private static float dirX = 0.0f;
	private static float dirZ = 1.0f;
	private static int[] group = new int[0];
	private static float[] rankT = new float[0];
	/** Comprimento da fita (blocos) e raio dela (grossura). */
	private static final float RIBBON_LEN = 0.9f;
	/** Fracao dos bloquinhos do corpo que a chama carrega; os outros ficam escondidos e voltam junto. */
	private static final double RIBBON_SHARE = 0.2;
	private static final float RIBBON_RADIUS = 0.26f;

	/** Ordem na fita: a cabeca vai na frente, os pes no fim da fita. */
	private static void assignRibbons(List<Cube> cubes) {
		if (rankT.length != n) {
			rankT = new float[n];
		}
		java.util.List<Integer> order = new java.util.ArrayList<>();
		for (int i = 0; i < n; i++) {
			rankT[i] = -1.0f; // nao vai na chama (fica escondido junto do jogador)
			if ((i * 0.6180339) % 1.0 < RIBBON_SHARE) {
				order.add(i);
			}
		}
		order.sort((a, b) -> Float.compare(cubes.get(b).cy(), cubes.get(a).cy()));
		for (int r = 0; r < order.size(); r++) {
			rankT[order.get(r)] = order.size() <= 1 ? 0.0f : r / (float) (order.size() - 1);
		}
	}

	private static void updateDir(Minecraft mc) {
		if (mc.player == null) {
			return;
		}
		Vec3 d = mc.player.getDeltaMovement();
		double s = Math.hypot(d.x, d.z);
		if (s > 0.03) {
			dirX += (float) (d.x / s - dirX) * 0.4f;
			dirZ += (float) (d.z / s - dirZ) * 0.4f;
		}
		float l = (float) Math.hypot(dirX, dirZ);
		if (l < 1.0e-3f) {
			dirX = 0.0f;
			dirZ = 1.0f;
		} else {
			dirX /= l;
			dirZ /= l;
		}
	}

	private static final int TRAIL_SAMPLES = 48;
	private static final java.util.ArrayList<double[]> trail = new java.util.ArrayList<>();
	private static final double[] trX = new double[TRAIL_SAMPLES];
	private static final double[] trY = new double[TRAIL_SAMPLES];
	private static final double[] trZ = new double[TRAIL_SAMPLES];

	/** Guarda por onde o jogador passou e amostra esse caminho: a chama segue o mesmo caminho dele. */
	private static void updateTrail(Minecraft mc) {
		if (mc.player == null) {
			return;
		}
		double ox = mc.player.getX();
		double oy = mc.player.getY() + 1.0;
		double oz = mc.player.getZ();
		if (trail.isEmpty() || dist3(trail.get(0), ox, oy, oz) > 0.05) {
			trail.add(0, new double[] {ox, oy, oz});
		}
		double len = 0.0;
		double lx = ox, ly = oy, lz = oz;
		for (int m = 0; m < trail.size(); m++) {
			double[] pt = trail.get(m);
			len += dist3(pt, lx, ly, lz);
			lx = pt[0];
			ly = pt[1];
			lz = pt[2];
			if (len > RIBBON_LEN + 0.5) {
				while (trail.size() > m + 1) {
					trail.remove(trail.size() - 1);
				}
				break;
			}
		}
		double cx = ox, cy = oy, cz = oz;
		double acc = 0.0;
		int m = 0;
		for (int k = 0; k < TRAIL_SAMPLES; k++) {
			double target = k * RIBBON_LEN / (TRAIL_SAMPLES - 1);
			boolean found = false;
			while (m < trail.size()) {
				double[] pt = trail.get(m);
				double seg = dist3(pt, cx, cy, cz);
				if (acc + seg >= target && seg > 1.0e-9) {
					double f = (target - acc) / seg;
					trX[k] = cx + (pt[0] - cx) * f;
					trY[k] = cy + (pt[1] - cy) * f;
					trZ[k] = cz + (pt[2] - cz) * f;
					found = true;
					break;
				}
				acc += seg;
				cx = pt[0];
				cy = pt[1];
				cz = pt[2];
				m++;
			}
			if (!found) { // o caminho acabou: o resto fica juntinho atras, como a cauda de uma chama
				double rest = (target - acc) * 0.3;
				trX[k] = cx - dirX * rest;
				trY[k] = cy;
				trZ[k] = cz - dirZ * rest;
			}
		}
	}

	private static double dist3(double[] p, double x, double y, double z) {
		return Math.sqrt((p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y) + (p[2] - z) * (p[2] - z));
	}

	/**
	 * O corpo vira uma chama gordinha e solta de bloquinhos: segue o caminho do jogador, larga na cabeca e
	 * afina na ponta, ondulando e subindo de leve como fogo. Quem controla e o jogador.
	 */
	private static void floatStep(Minecraft mc, int i, float dt, long now) {
		float t = rankT[i];
		double time = now / 1.0e9;
		if (t < 0.0f) { // escondido: junto do jogador
			float h = 1.0f - (float) Math.exp(-12.0f * dt);
			for (int j = 0; j < K; j++) {
				int p = i * K + j;
				px[p] += (mc.player.getX() - px[p]) * h;
				py[p] += (mc.player.getY() + 1.0 - py[p]) * h;
				pz[p] += (mc.player.getZ() - pz[p]) * h;
			}
			return;
		}
		double fi = t * (TRAIL_SAMPLES - 1);
		int k0 = Math.min((int) fi, TRAIL_SAMPLES - 2);
		double fr = fi - k0;
		double bx = trX[k0] + (trX[k0 + 1] - trX[k0]) * fr;
		double by = trY[k0] + (trY[k0 + 1] - trY[k0]) * fr;
		double bz = trZ[k0] + (trZ[k0 + 1] - trZ[k0]) * fr;
		double lx = -dirZ;
		double lz = dirX;
		double radius = RIBBON_RADIUS * Math.pow(Math.sin(Math.PI * (0.04 + 0.92 * t)), 0.75) + 0.03;
		double wob = Math.sin(time * 6.0 - t * 7.0) * 0.03 * (0.3 + t);
		double flick = Math.sin(time * 8.0 - t * 5.0 + 1.3) * 0.02 * (0.3 + t);
		bx += lx * wob;
		bz += lz * wob;
		by += flick + t * 0.22; // sobe de leve para a ponta, como chama
		float a = 1.0f - (float) Math.exp(-14.0f * dt);
		Quaternionf q = new Quaternionf();
		Quaternionf dq = new Quaternionf();
		for (int j = 0; j < K; j++) {
			int p = i * K + j;
			double ang = i * 2.399963 + j * 1.5708 + time * 1.5;
			double rad = radius * Math.sqrt(((i * 0.618034 + j * 0.25) % 1.0));
			double tx = bx + lx * Math.cos(ang) * rad;
			double ty = by + Math.sin(ang) * rad;
			double tz = bz + lz * Math.cos(ang) * rad;
			px[p] += (tx - px[p]) * a;
			py[p] += (ty - py[p]) * a;
			pz[p] += (tz - pz[p]) * a;
			q.set(qx[p], qy[p], qz[p], qw[p]);
			float w = (float) Math.sqrt(wx[p] * wx[p] + wy[p] * wy[p] + wz[p] * wz[p]);
			if (w > 1.0e-3f) {
				dq.rotationAxis(w * dt * 2.0f, wx[p] / w, wy[p] / w, wz[p] / w);
				dq.mul(q, q);
			}
			q.normalize();
			qx[p] = q.x;
			qy[p] = q.y;
			qz[p] = q.z;
			qw[p] = q.w;
		}
	}

	private static void stepPiece(Minecraft mc, BlockPos.MutableBlockPos pos, Quaternionf q, Quaternionf dq,
			int p, float dt, float r) {
		if (sleeping[p]) {
			return;
		}
		int steps = 2;
		float h = dt / steps;
		for (int s = 0; s < steps; s++) {
			vy[p] -= GRAVITY * h;
			float air = (float) Math.exp(-AIR_DRAG * h);
			vx[p] *= air;
			vz[p] *= air;
			px[p] += vx[p] * h;
			py[p] += vy[p] * h;
			pz[p] += vz[p] * h;

			// Altura do chao onde esta (so recalcula ao mudar de bloco).
			int cx = (int) Math.floor(px[p]);
			int cz = (int) Math.floor(pz[p]);
			if (cx != cellX[p] || cz != cellZ[p] || py[p] - r > gy[p] + 2.0) {
				gy[p] = BlockBody.groundHeight(mc, pos, px[p], py[p] + 1.0, pz[p]);
				cellX[p] = cx;
				cellZ[p] = cz;
			}

			boolean onGround = false;
			double floor = gy[p] + r;
			if (vy[p] <= 0.0f && py[p] <= floor) { // so bate no chao descendo (assim saem de dentro da terra)
				py[p] = floor;
				if (vy[p] < -0.8f) {
					vy[p] = -vy[p] * BOUNCE;
					vx[p] *= 0.8f;
					vz[p] *= 0.8f;
					randomSpin(p, 5.0f);
				} else {
					vy[p] = 0.0f;
					onGround = true;
				}
			}

			q.set(qx[p], qy[p], qz[p], qw[p]);
			if (onGround) {
				// Rola: gira em volta do eixo perpendicular ao movimento, e o atrito vai freando.
				float speed = (float) Math.hypot(vx[p], vz[p]);
				float fr = (float) Math.exp(-FRICTION * h);
				vx[p] *= fr;
				vz[p] *= fr;
				if (speed > 0.02f) {
					dq.rotationAxis(speed * h / r * 0.9f, vz[p] / speed, 0.0f, -vx[p] / speed);
					dq.mul(q, q);
				}
				if (speed < 0.06f) {
					vx[p] = 0.0f;
					vz[p] = 0.0f;
					sleeping[p] = true;
				}
			} else {
				float w = (float) Math.sqrt(wx[p] * wx[p] + wy[p] * wy[p] + wz[p] * wz[p]);
				if (w > 1.0e-3f) {
					dq.rotationAxis(w * h, wx[p] / w, wy[p] / w, wz[p] / w);
					dq.mul(q, q);
				}
			}
			q.normalize();
			qx[p] = q.x;
			qy[p] = q.y;
			qz[p] = q.z;
			qw[p] = q.w;
			if (sleeping[p]) {
				break;
			}
		}
	}

	// ------------------------------------------------------------------ desenho

	/** Desenha as pecas soltas no mundo (chamado todo quadro, mesmo em primeira pessoa). */
	static void render(LevelRenderContext ctx) {
		Minecraft mc = Minecraft.getInstance();
		if (list == null || tex == null || mc.level == null) {
			return;
		}
		update(mc);
		final long now = System.nanoTime();
		boolean any = false;
		for (int i = 0; i < n && !any; i++) {
			any = !gone[i] && looseSince[i] != 0L && !flightRec[i] && !fresh[i];
		}
		if (!any) {
			return;
		}
		final Vec3 cam = ctx.levelState().cameraRenderState.pos;
		ctx.submitNodeCollector().submitCustomGeometry(new PoseStack(), RenderTypes.entityCutout(tex), (pose, vc) -> {
			Matrix4f m = new Matrix4f();
			Quaternionf q = new Quaternionf();
			for (int i = 0; i < n; i++) {
				if (gone[i] || looseSince[i] == 0L || flightRec[i] || fresh[i] || (floating[i] && rankT[i] < 0.0f)) {
					continue;
				}
				Cube c = list.get(i);
				float fade = 1.0f;
				if (fadeAt[i] != 0L && now > fadeAt[i]) {
					float x = Math.clamp((now - fadeAt[i]) / (FADE * 1.0e9f), 0.0f, 1.0f);
					fade = 1.0f - x * x * (3.0f - 2.0f * x);
				}
				float half = 0.5f * PIECE_PX * c.scale() * WORLD_PX * fade;
				for (int j = 0; j < K; j++) {
					int p = i * K + j;
					q.set(qx[p], qy[p], qz[p], qw[p]);
					m.identity().translate((float) (px[p] - cam.x), (float) (py[p] - cam.y), (float) (pz[p] - cam.z))
						.rotate(q);
					BlockBody.drawBox(vc, m, half, half, half, c.u(), c.v(), light[i]);
				}
			}
		});
	}
}
