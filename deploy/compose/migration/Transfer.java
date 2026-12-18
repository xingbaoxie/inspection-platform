import java.sql.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import org.flywaydb.core.Flyway;

/** One-shot import for the cutover to a fresh, Flyway-initialized schema. */
public class Transfer {
  static String q(String id) {
    if (!id.matches("[a-z0-9_]+")) throw new IllegalArgumentException(id);
    return "`"+id+"`";
  }
  static List<String> strings(Connection c,String sql) throws SQLException {
    try (var st=c.createStatement();var r=st.executeQuery(sql)) {
      var values=new ArrayList<String>();
      while(r.next()) values.add(r.getString(1));
      return values;
    }
  }
  static Object field(ResultSet row,int i,int type,boolean normalize) throws Exception {
    if(row.getObject(i)==null)return null;
    return switch(type) {
      case Types.BOOLEAN, Types.BIT -> row.getBoolean(i);
      case Types.TIMESTAMP -> row.getObject(i,java.time.LocalDateTime.class);
      case Types.INTEGER -> row.getInt(i);
      case Types.BIGINT -> row.getLong(i);
      case Types.DOUBLE -> row.getDouble(i);
      case Types.VARCHAR,Types.LONGVARCHAR,Types.CHAR -> {
        String s=row.getString(i);
        yield normalize?s.replace("http://127.0.0.1:18083/model-files/","http://192.168.50.186:8080/model-files/")
            .replace("http://192.168.50.35:15175/model-files/","http://192.168.50.186:8080/model-files/"):s;
      }
      default -> throw new SQLException("Unsupported column "+type);
    };
  }
  static List<String> scan(Connection c,String table,String columns,int[] types,PreparedStatement dst) throws Exception {
    var rows=new ArrayList<String>();
    try (var st=c.createStatement();var rs=st.executeQuery("SELECT "+columns+" FROM "+q(table))) {
      var md=MessageDigest.getInstance("SHA-256");
      boolean fix=dst!=null && Set.of("detection_runs","task_events","alarms","app_users","robot_inspection_images").contains(table);
      while(rs.next()) {
        for(int i=0;i<types.length;i++) {
          Object val=field(rs,i+1,types[i],fix);
          if(dst!=null)dst.setObject(i+1,val);
          String s=val==null?"-":val.toString().length()+":"+val;
          md.update(s.getBytes(StandardCharsets.UTF_8));
        }
        rows.add(HexFormat.of().formatHex(md.digest()));
        if(dst!=null)dst.executeUpdate();
      }
    }
    Collections.sort(rows);return rows;
  }
  public static void main(String[] args)throws Exception{
    String url=System.getenv("DB_URL").replace("connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true","connectionTimeZone=Asia/Shanghai&forceConnectionTimeZoneToSession=true"),user="inspection",pw=System.getenv("DB_PASSWORD");
    var flyway=Flyway.configure().dataSource(url,user,pw).locations("classpath:db/migration").load();
    flyway.migrate();
    if(!"43".equals(flyway.info().current().getVersion().toString())) throw new IllegalStateException("Unexpected schema version");
    if(args.length==0)return;
    try (var src=DriverManager.getConnection("jdbc:h2:file:/transfer/source;MODE=MySQL;DATABASE_TO_LOWER=TRUE;IFEXISTS=TRUE;ACCESS_MODE_DATA=r","sa","");
         var dst=DriverManager.getConnection(url,user,pw);var stmt=dst.createStatement()) {
      var tables=strings(src,"select table_name from information_schema.tables where table_schema='public' and table_type='BASE TABLE' order by table_name");
      tables.remove("flyway_schema_history");
      tables.remove("refresh_tokens");
      if(!tables.contains("app_users") || !tables.contains("task_executions"))throw new IllegalStateException("source missing");
      for(String t:tables) {
        if(!t.startsWith("rbac_") && !strings(dst,"SELECT 1 FROM "+q(t)+" LIMIT 1").isEmpty())throw new IllegalStateException("Target not empty: "+t);
      }
      // H2 TIMESTAMP defaults to microseconds. MySQL TIMESTAMP alone drops fractions.
      // Keep the four timestamp fields at source precision on the fresh destination.
      stmt.execute("ALTER TABLE robot_heartbeat_status MODIFY last_heartbeat_at TIMESTAMP(6) NULL, "
          + "MODIFY last_online_at TIMESTAMP(6) NULL, MODIFY status_updated_at TIMESTAMP(6) NOT NULL, "
          + "MODIFY capability_reported_at TIMESTAMP(6) NULL");
      dst.setAutoCommit(false);
      try {
        stmt.execute("SET FOREIGN_KEY_CHECKS=0");
        int total=0;
        for(String t:tables) {
          StringJoiner names=new StringJoiner(","),ph=new StringJoiner(",");
          int[] types;
          try(var r=src.createStatement().executeQuery("SELECT * FROM "+q(t)+" WHERE 1=0")) {
            var m=r.getMetaData();types=new int[m.getColumnCount()];
            for(int i=0;i<types.length;i++){names.add(q(m.getColumnName(i+1)));ph.add("?");types[i]=m.getColumnType(i+1);}
          }
          if(t.startsWith("rbac_"))stmt.executeUpdate("DELETE FROM "+q(t));
          try(var ins=dst.prepareStatement("INSERT INTO "+q(t)+" ("+names+") VALUES ("+ph+")")) {
            var from=scan(src,t,names.toString(),types,ins);
            if(!scan(dst,t,names.toString(),types,null).equals(from))throw new SQLException("Digest mismatch "+t);
            total+=from.size();
            if(!from.isEmpty())System.out.println("Verified "+t+" "+from.size());
          }
        }
        stmt.execute("SET FOREIGN_KEY_CHECKS=1");
        try(var keys=stmt.executeQuery("SELECT TABLE_NAME,COLUMN_NAME,REFERENCED_TABLE_NAME,REFERENCED_COLUMN_NAME FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_NAME IS NOT NULL")){
          while(keys.next()){
            String a=q(keys.getString(1)),b=q(keys.getString(2)),p=q(keys.getString(3)),k=q(keys.getString(4));
            if(!strings(dst,"SELECT 1 FROM "+a+" a LEFT JOIN "+p+" p ON a."+b+"=p."+k+" WHERE a."+b+" IS NOT NULL AND p."+k+" IS NULL LIMIT 1").isEmpty())
              throw new SQLException("Unmatched reference "+a+"."+b);
          }
        }
        if(args[0].equals("apply"))dst.commit();else dst.rollback();
        System.out.println("Verified tables="+tables.size()+" rows="+total+" mode="+args[0]);
      } catch(Exception e) {dst.rollback();throw e;}
    }
  }
}
