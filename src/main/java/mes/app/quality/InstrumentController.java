package mes.app.quality;

import mes.domain.entity.User;
import mes.domain.model.AjaxResult;
import mes.domain.services.SqlRunner;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 계측기 기준정보(instrument) · 계측기 관리(instrument_history : 교정 · 점검 · 수리 · 폐기 이력)
 * 사업계획서 품질관리 '계측기기준정보' · '계측기 관리' (2026-11-25).
 * 예전 계측기 기준정보 화면은 화면 안 목업 자료로만 움직였다.
 */
@RestController
@RequestMapping("/api/quality/instrument")
public class InstrumentController {

	@Autowired
	SqlRunner sqlRunner;

	private static String nz(String s) { return StringUtils.hasText(s) ? s.trim() : null; }

	private static Integer toInt(String s) {
		if (!StringUtils.hasText(s)) return null;
		try { return Integer.valueOf(s.replace(",", "").trim()); } catch (Exception e) { return null; }
	}

	// ───────────── 계측기 기준정보 ─────────────

	@GetMapping("/read")
	public AjaxResult read(
			@RequestParam(value = "auto_level", required = false) String autoLevel,
			@RequestParam(value = "state", required = false) String state,
			@RequestParam(value = "keyword", required = false) String keyword,
			@RequestParam(value = "spjangcd", required = false) String spjangcd) {

		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("autoLevel", nz(autoLevel));
		p.addValue("state", nz(state));
		p.addValue("keyword", nz(keyword));
		p.addValue("spjangcd", nz(spjangcd));

		String sql = """
			select i.id as inst_id
			     , i."Code" as code, i."Name" as name, i."Model" as model, i."ManageNo" as manage_no
			     , i."AutoLevel" as auto_level
			     , case i."AutoLevel" when 'manual' then '수동' when 'semi' then '반자동' when 'auto' then '자동' end as auto_level_name
			     , i."Scope" as scope
			     , case i."Scope" when 'all' then '전체' when 'part' then '부분' end as scope_name
			     , i."CertAuto" as cert_auto, i."CalibCycle" as calib_cycle
			     , i."State" as state
			     , case i."State" when 'use' then '사용' when 'calib' then '검정중' when 'scrap' then '폐기' end as state_name
			     , i."Dept" as dept, i."InspectItems" as inspect_items, i."FunctionDesc" as function_desc
			     , i."DbItems" as db_items, i."Description" as description, i.spjangcd
			     , to_char(h.last_calib, 'yyyy-mm-dd') as last_calib_date
			     , to_char(coalesce(h.next_date, h.last_calib + make_interval(months => coalesce(i."CalibCycle", 0))), 'yyyy-mm-dd') as next_calib_date
			from instrument i
			left join lateral (
			    select max(x."HistDate") filter (where x."HistType" = 'calib') as last_calib
			         , max(x."NextDate") as next_date
			    from instrument_history x where x."Instrument_id" = i.id
			) h on true
			where 1 = 1
			""";
		if (p.getValue("spjangcd") != null) sql += " and (i.spjangcd = :spjangcd or i.spjangcd is null) ";
		if (p.getValue("autoLevel") != null) sql += " and i.\"AutoLevel\" = :autoLevel ";
		if (p.getValue("state") != null) sql += " and i.\"State\" = :state ";
		if (p.getValue("keyword") != null) sql += " and (i.\"Name\" ilike concat('%%', :keyword, '%%') or i.\"Code\" ilike concat('%%', :keyword, '%%')) ";
		sql += " order by i.\"Code\" ";

		AjaxResult result = new AjaxResult();
		result.data = this.sqlRunner.getRows(sql, p);
		return result;
	}

	@PostMapping("/save")
	public AjaxResult save(@RequestParam Map<String, String> f, Authentication auth) {
		AjaxResult result = new AjaxResult();
		User user = (User) auth.getPrincipal();

		if (!StringUtils.hasText(f.get("code")) || !StringUtils.hasText(f.get("name"))) {
			result.success = false;
			result.message = "계측기코드와 계측기명을 입력하세요.";
			return result;
		}

		MapSqlParameterSource p = new MapSqlParameterSource();
		Integer id = toInt(f.get("inst_id"));
		p.addValue("id", id);
		p.addValue("code", f.get("code").trim());
		p.addValue("name", f.get("name").trim());
		p.addValue("model", nz(f.get("model")));
		p.addValue("manageNo", nz(f.get("manage_no")));
		p.addValue("autoLevel", nz(f.get("auto_level")));
		p.addValue("scope", nz(f.get("scope")));
		p.addValue("certAuto", nz(f.get("cert_auto")));
		p.addValue("calibCycle", toInt(f.get("calib_cycle")));
		p.addValue("state", StringUtils.hasText(f.get("state")) ? f.get("state") : "use");
		p.addValue("dept", nz(f.get("dept")));
		p.addValue("inspectItems", nz(f.get("inspect_items")));
		p.addValue("functionDesc", nz(f.get("function_desc")));
		p.addValue("dbItems", nz(f.get("db_items")));
		p.addValue("description", nz(f.get("description")));
		p.addValue("spjangcd", nz(f.get("spjangcd")));
		p.addValue("userId", user.getId());

		// 코드 중복
		Map<String, Object> dup = this.sqlRunner.getRow(
			"select count(*) as cnt from instrument where \"Code\" = :code and id <> coalesce(cast(:id as integer), -1)", p);
		if (dup != null && ((Number) dup.get("cnt")).intValue() > 0) {
			result.success = false;
			result.message = "같은 계측기코드가 있습니다.";
			return result;
		}

		if (id == null) {
			Map<String, Object> row = this.sqlRunner.getRow("""
				insert into instrument ("Code", "Name", "Model", "ManageNo", "AutoLevel", "Scope", "CertAuto", "CalibCycle",
				    "State", "Dept", "InspectItems", "FunctionDesc", "DbItems", "Description", spjangcd, "_created", "_creater_id")
				values (:code, :name, :model, :manageNo, :autoLevel, :scope, :certAuto, :calibCycle,
				    :state, :dept, :inspectItems, :functionDesc, :dbItems, :description, :spjangcd, now(), :userId)
				returning id
				""", p);
			result.data = row;
		} else {
			this.sqlRunner.execute("""
				update instrument set "Code" = :code, "Name" = :name, "Model" = :model, "ManageNo" = :manageNo,
				    "AutoLevel" = :autoLevel, "Scope" = :scope, "CertAuto" = :certAuto, "CalibCycle" = :calibCycle,
				    "State" = :state, "Dept" = :dept, "InspectItems" = :inspectItems, "FunctionDesc" = :functionDesc,
				    "DbItems" = :dbItems, "Description" = :description, "_modified" = now(), "_modifier_id" = :userId
				where id = :id
				""", p);
			result.data = Map.of("id", id);
		}
		return result;
	}

	@PostMapping("/delete")
	public AjaxResult delete(@RequestParam("id") Integer id) {
		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("id", id);
		this.sqlRunner.execute("delete from instrument where id = :id", p);   // 이력은 on delete cascade
		return new AjaxResult();
	}

	// ───────────── 계측기 관리 (교정 · 점검 · 수리 · 폐기 이력) ─────────────

	@GetMapping("/history")
	public AjaxResult history(
			@RequestParam(value = "instrument_id", required = false) String instrumentId,
			@RequestParam(value = "start", required = false) String start,
			@RequestParam(value = "end", required = false) String end,
			@RequestParam(value = "hist_type", required = false) String histType,
			@RequestParam(value = "keyword", required = false) String keyword,
			@RequestParam(value = "spjangcd", required = false) String spjangcd) {

		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("instrumentId", toInt(instrumentId));
		p.addValue("start", nz(start));
		p.addValue("end", nz(end));
		p.addValue("histType", nz(histType));
		p.addValue("keyword", nz(keyword));
		p.addValue("spjangcd", nz(spjangcd));

		String sql = """
			select h.id as hist_id, h."Instrument_id" as instrument_id
			     , i."Code" as inst_code, i."Name" as inst_name, i."ManageNo" as manage_no
			     , to_char(h."HistDate", 'yyyy-mm-dd') as hist_date
			     , h."HistType" as hist_type
			     , case h."HistType" when 'calib' then '교정' when 'check' then '점검' when 'repair' then '수리' when 'scrap' then '폐기' end as hist_type_name
			     , h."Result" as result
			     , case h."Result" when 'pass' then '합격' when 'fail' then '불합격' end as result_name
			     , to_char(h."NextDate", 'yyyy-mm-dd') as next_date
			     , h."Agency" as agency, h."CertNo" as cert_no, h."Cost" as cost, h."Manager" as manager
			     , h."Description" as description
			from instrument_history h
			inner join instrument i on i.id = h."Instrument_id"
			where 1 = 1
			""";
		if (p.getValue("spjangcd") != null) sql += " and (h.spjangcd = :spjangcd or h.spjangcd is null) ";
		if (p.getValue("instrumentId") != null) sql += " and h.\"Instrument_id\" = :instrumentId ";
		if (p.getValue("start") != null) sql += " and h.\"HistDate\" >= cast(:start as date) ";
		if (p.getValue("end") != null) sql += " and h.\"HistDate\" <= cast(:end as date) ";
		if (p.getValue("histType") != null) sql += " and h.\"HistType\" = :histType ";
		if (p.getValue("keyword") != null) sql += " and (i.\"Name\" ilike concat('%%', :keyword, '%%') or i.\"Code\" ilike concat('%%', :keyword, '%%')) ";
		sql += " order by h.\"HistDate\" desc, h.id desc ";

		AjaxResult result = new AjaxResult();
		result.data = this.sqlRunner.getRows(sql, p);
		return result;
	}

	@PostMapping("/history_save")
	public AjaxResult historySave(@RequestParam Map<String, String> f, Authentication auth) {
		AjaxResult result = new AjaxResult();
		User user = (User) auth.getPrincipal();

		Integer instId = toInt(f.get("instrument_id"));
		if (instId == null || !StringUtils.hasText(f.get("hist_date")) || !StringUtils.hasText(f.get("hist_type"))) {
			result.success = false;
			result.message = "계측기 · 실시일 · 구분을 입력하세요.";
			return result;
		}

		MapSqlParameterSource p = new MapSqlParameterSource();
		Integer id = toInt(f.get("hist_id"));
		p.addValue("id", id);
		p.addValue("instId", instId);
		p.addValue("histDate", f.get("hist_date"));
		p.addValue("histType", f.get("hist_type"));
		p.addValue("result", nz(f.get("result")));
		p.addValue("nextDate", nz(f.get("next_date")));
		p.addValue("agency", nz(f.get("agency")));
		p.addValue("certNo", nz(f.get("cert_no")));
		p.addValue("cost", toInt(f.get("cost")));
		p.addValue("manager", nz(f.get("manager")));
		p.addValue("description", nz(f.get("description")));
		p.addValue("spjangcd", nz(f.get("spjangcd")));
		p.addValue("userId", user.getId());

		if (id == null) {
			result.data = this.sqlRunner.getRow("""
				insert into instrument_history ("Instrument_id", "HistDate", "HistType", "Result", "NextDate", "Agency",
				    "CertNo", "Cost", "Manager", "Description", spjangcd, "_created", "_creater_id")
				values (:instId, cast(:histDate as date), :histType, :result, cast(:nextDate as date), :agency,
				    :certNo, :cost, :manager, :description, :spjangcd, now(), :userId)
				returning id
				""", p);
		} else {
			this.sqlRunner.execute("""
				update instrument_history set "Instrument_id" = :instId, "HistDate" = cast(:histDate as date),
				    "HistType" = :histType, "Result" = :result, "NextDate" = cast(:nextDate as date), "Agency" = :agency,
				    "CertNo" = :certNo, "Cost" = :cost, "Manager" = :manager, "Description" = :description,
				    "_modified" = now(), "_modifier_id" = :userId
				where id = :id
				""", p);
			result.data = Map.of("id", id);
		}

		// 교정 · 검정 결과에 따라 계측기 상태도 맞춤 (폐기 → 폐기, 교정 합격 → 사용)
		if ("scrap".equals(f.get("hist_type"))) {
			this.sqlRunner.execute("update instrument set \"State\" = 'scrap' where id = :instId", p);
		} else if ("calib".equals(f.get("hist_type")) && "pass".equals(f.get("result"))) {
			this.sqlRunner.execute("update instrument set \"State\" = 'use' where id = :instId and \"State\" = 'calib'", p);
		}
		return result;
	}

	@PostMapping("/history_delete")
	public AjaxResult historyDelete(@RequestParam("id") Integer id) {
		MapSqlParameterSource p = new MapSqlParameterSource();
		p.addValue("id", id);
		this.sqlRunner.execute("delete from instrument_history where id = :id", p);
		return new AjaxResult();
	}
}
